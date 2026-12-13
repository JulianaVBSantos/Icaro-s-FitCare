package br.com.icaros.fitcare.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import br.com.icaros.fitcare.BibliotecaProgramasStorage
import br.com.icaros.fitcare.CatalogoExerciciosStorage
import br.com.icaros.fitcare.EventoAluno
import br.com.icaros.fitcare.EventoAlunoStorage
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.util.UUID

private val mutexSincronizacaoAluno = Mutex()
private val mutexSincronizacaoProfessor = Mutex()

class FirestoreSyncService(
    private val usuarioDao: UsuarioDao,
    private val database: FitCareDatabase,
    private val firebaseAuth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {

    companion object {
        private const val TAG = "FirestoreSyncService"

        private const val COLECAO_ALUNOS = "alunos"
        private val mutexSyncTreinosAluno = Mutex()
        private const val TIPO_ALUNO = "ALUNO"

        private const val INSERT = "INSERT"
        private const val UPDATE = "UPDATE"
        private const val DELETE = "DELETE"

        private const val PERFIL_PROFESSOR = "PROFESSOR"
        private const val PERFIL_ALUNO = "ALUNO"
    }

    suspend fun validarSessao(): Boolean {
        return try {
            val firebaseUser = firebaseAuth.currentUser ?: return false
            val usuarioLocal = usuarioDao.buscarPorFirebaseUid(firebaseUser.uid)
            usuarioLocal != null && usuarioLocal.ativo && usuarioLocal.perfil == PERFIL_PROFESSOR
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao validar sessão Firebase.", e)
            false
        }
    }

    fun obterUidAutenticado(): String? = firebaseAuth.currentUser?.uid

    fun obterFirestoreAutenticado(): FirebaseFirestore = firestore

    suspend fun sincronizarNotificacoesLidasProfessor(context: Context): Boolean {
        val uid = firebaseAuth.currentUser?.uid ?: return false
        return try {
            val prefs = context.getSharedPreferences("fitcare_notificacoes", Context.MODE_PRIVATE)
            val locais = prefs.getStringSet("notificacoes_lidas_ids", emptySet())
                ?.toSet()
                ?: emptySet()

            val docRef = firestore.collection("usuarios").document(uid)
            val snap = docRef.get().await()

            @Suppress("UNCHECKED_CAST")
            val remotas = (snap.get("notificacoesLidasIds") as? List<String>)
                ?.toSet()
                ?: emptySet()

            val combinadas = locais + remotas

            if (combinadas != locais) {
                prefs.edit()
                    .putStringSet("notificacoes_lidas_ids", combinadas)
                    .apply()
            }

            if (combinadas != remotas && combinadas.isNotEmpty()) {
                docRef.set(
                    mapOf(
                        "notificacoesLidasIds" to combinadas.toList(),
                        "notificacoesUpdatedAt" to System.currentTimeMillis()
                    ),
                    SetOptions.merge()
                ).await()
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao sincronizar notificações lidas do professor.", e)
            false
        }
    }

    suspend fun sincronizarAlunos(): Boolean {
        val firebaseUser = firebaseAuth.currentUser ?: return false
        val uid = firebaseUser.uid

        return try {
            val usuarioLocal = usuarioDao.buscarPorFirebaseUid(uid)

            if (
                usuarioLocal == null ||
                !usuarioLocal.ativo ||
                usuarioLocal.perfil != PERFIL_PROFESSOR
            ) {
                return false
            }

            val syncDao = database.syncOperationDao()
            val alunoDao = database.alunoDao()

            val operacoes = syncDao.listarPendentes()
                .filter { it.entityType == TIPO_ALUNO }

            if (operacoes.isEmpty()) {
                return true
            }

            var todasConcluidas = true

            for (operacao in operacoes) {
                try {
                    val remoteDocumentId = operacao.remoteDocumentId
                        ?: throw IllegalStateException(
                            "Operação ${operacao.id} sem remoteDocumentId."
                        )

                    val documento = firestore
                        .collection(COLECAO_ALUNOS)
                        .document(remoteDocumentId)

                    when (operacao.operationType.uppercase()) {
                        INSERT, UPDATE -> {
                            val aluno = alunoDao.buscarPorIdDireto(
                                operacao.localEntityId
                            )

                            if (aluno == null || aluno.professorId != usuarioLocal.id || aluno.firebaseId != remoteDocumentId) {
                                syncDao.remover(operacao.id)
                                continue
                            }

                            val usuarioAluno = usuarioDao.buscarPorAlunoId(aluno.id)

                            val alunoAuthUid = usuarioAluno
                                ?.takeIf {
                                    it.perfil == PERFIL_ALUNO &&
                                            it.ativo &&
                                            it.email.equals(aluno.email, ignoreCase = true)
                                }
                                ?.firebaseUid
                                ?.takeIf { it.isNotBlank() }

                            val emailNormalizado = aluno.email.trim().lowercase()

                            val profDoc = runCatching {
                                firestore.collection("usuarios").document(uid).get().await()
                            }.getOrNull()
                            val nomeProfessorAtual = profDoc?.getString("nome")
                                ?.takeIf { it.isNotBlank() }
                                ?: usuarioLocal.nome
                            val fotoProfessorAtual = profDoc?.getString("fotoPerfilBase64").orEmpty()

                            val dadosRemotos = hashMapOf<String, Any>(
                                "firebaseId" to remoteDocumentId,
                                "professorUid" to uid,
                                "nomeProfessor" to nomeProfessorAtual,
                                "nome" to aluno.nome,
                                "email" to emailNormalizado,
                                "dataCadastro" to aluno.dataCadastro,
                                "objetivo" to aluno.objetivo,
                                "status" to aluno.status,
                                "observacoesProfissionais" to aluno.observacoesProfissionais,
                                "condicoes" to aluno.condicoes,
                                "restricoes" to aluno.restricoes
                            )
                            if (fotoProfessorAtual.isNotBlank()) {
                                dadosRemotos["fotoProfessorBase64"] = fotoProfessorAtual
                            }
                            if (alunoAuthUid != null) {
                                dadosRemotos["alunoAuthUid"] = alunoAuthUid
                            }
                            documento.set(dadosRemotos, SetOptions.merge()).await()
                        }

                        DELETE -> {
                            documento.delete().await()
                        }

                        else -> {
                            syncDao.remover(operacao.id)
                            continue
                        }
                    }
                    syncDao.remover(operacao.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    todasConcluidas = false
                    Log.e(TAG, "Falha na operação ${operacao.id}.", e)
                    try {
                        syncDao.registrarFalha(operacao.id, e.message ?: e.javaClass.simpleName)
                    } catch (_: Exception) {
                    }
                }
            }
            todasConcluidas
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao sincronizar alunos.", e)
            false
        }
    }

    suspend fun sincronizarLeituraAlunos(): Boolean {
        val firebaseUser = firebaseAuth.currentUser ?: return false
        val uid = firebaseUser.uid
        val emailAuth = firebaseUser.email?.trim()?.lowercase().orEmpty()
        return try {
            var usuarioLocal = usuarioDao.buscarPorFirebaseUid(uid)
                ?: emailAuth.takeIf { it.isNotBlank() }?.let { usuarioDao.buscarPorEmail(it) }
            if (usuarioLocal == null && emailAuth.isNotBlank()) {
                val docProf = firestore.collection("usuarios").document(uid).get().await()
                if (docProf.exists() && docProf.getString("perfil") == PERFIL_PROFESSOR) {
                    val novoId = usuarioDao.inserir(
                        UsuarioEntity(
                            nome = docProf.getString("nome") ?: emailAuth.substringBefore("@"),
                            email = emailAuth,
                            senhaHash = "",
                            perfil = PERFIL_PROFESSOR,
                            ativo = docProf.getBoolean("ativo") ?: true,
                            firebaseUid = uid
                        )
                    )
                    usuarioLocal = usuarioDao.buscarPorId(novoId)
                }
            } else if (usuarioLocal != null && usuarioLocal.firebaseUid.isNullOrBlank()) {
                usuarioDao.atualizarFirebaseUid(usuarioLocal.id, uid)
                usuarioLocal = usuarioLocal.copy(firebaseUid = uid)
            }
            val professorLocalId = SessaoUsuario.usuarioAtual?.id
                ?: usuarioLocal?.id
                ?: return false
            val resultado = firestore
                .collection(COLECAO_ALUNOS)
                .whereEqualTo("professorUid", uid)
                .get()
                .await()
            val alunoDao = database.alunoDao()
            val syncDao = database.syncOperationDao()
            val firebaseIdsRemotos = mutableSetOf<String>()
            for (documento in resultado.documents) {
                try {
                    val firebaseId = documento.getString("firebaseId") ?: documento.id
                    firebaseIdsRemotos.add(firebaseId)
                    val emailRemoto = documento.getString("email")?.trim()?.lowercase().orEmpty()
                    val nomeRemoto = documento.getString("nome").orEmpty()
                    val alunoExistente = alunoDao.buscarPorFirebaseId(firebaseId)
                        ?: emailRemoto.takeIf { it.isNotBlank() }
                            ?.let { alunoDao.buscarPorEmail(it) }
                    if (alunoExistente != null) {
                        val operacoesPendentes = syncDao.buscarPorRegistro(
                            TIPO_ALUNO,
                            alunoExistente.id
                        )
                        if (operacoesPendentes.isNotEmpty()) {
                            continue
                        }
                        val condicoesRemotas =
                            documento.getString("condicoes") ?: alunoExistente.condicoes
                        val restricoesRemotas =
                            documento.getString("restricoes") ?: alunoExistente.restricoes
                        val statusRemoto = documento.getString("status")?.takeIf { it.isNotBlank() }
                            ?: alunoExistente.status
                        val obsRemotas = documento.getString("observacoesProfissionais")
                            ?: alunoExistente.observacoesProfissionais
                        val objRemoto = documento.getString("objetivo") ?: alunoExistente.objetivo
                        val dataRemota =
                            documento.getString("dataCadastro") ?: alunoExistente.dataCadastro
                        val atualizado = alunoExistente.copy(
                            professorId = professorLocalId,
                            firebaseId = firebaseId,
                            nome = nomeRemoto.ifBlank { alunoExistente.nome },
                            email = emailRemoto.ifBlank { alunoExistente.email },
                            dataCadastro = dataRemota,
                            objetivo = objRemoto,
                            status = statusRemoto,
                            observacoesProfissionais = obsRemotas,
                            condicoes = condicoesRemotas,
                            restricoes = restricoesRemotas
                        )
                        if (atualizado != alunoExistente) {
                            alunoDao.atualizar(atualizado)
                        }
                    } else {
                        val statusRemoto =
                            documento.getString("status")?.takeIf { it.isNotBlank() } ?: "Normal"
                        val novoAluno = AlunoEntity(
                            nome = nomeRemoto,
                            email = emailRemoto,
                            dataCadastro = documento.getString("dataCadastro") ?: "",
                            objetivo = documento.getString("objetivo") ?: "",
                            status = statusRemoto,
                            observacoesProfissionais = documento.getString("observacoesProfissionais")
                                ?: "",
                            condicoes = documento.getString("condicoes") ?: "",
                            restricoes = documento.getString("restricoes") ?: "",
                            professorId = professorLocalId,
                            firebaseId = firebaseId
                        )
                        try {
                            alunoDao.inserir(novoAluno)
                        } catch (_: Exception) {
                            val orfao = emailRemoto.takeIf { it.isNotBlank() }
                                ?.let { alunoDao.buscarPorEmail(it) }
                            if (orfao != null) {
                                alunoDao.atualizar(novoAluno.copy(id = orfao.id))
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Erro ao processar aluno remoto ${documento.id}", e)
                }
            }
// Só remove localmente se o servidor retornou dados válidos e o aluno não existe mais lá
            if (firebaseIdsRemotos.isNotEmpty()) {
                val alunosLocais = alunoDao.listarAlunosDoProfessorDireto(professorLocalId)
                for (local in alunosLocais) {
                    val fbId = local.firebaseId
                    if (!fbId.isNullOrBlank() && fbId !in firebaseIdsRemotos) {
                        val pendentes = syncDao.buscarPorRegistro(TIPO_ALUNO, local.id)
                        if (pendentes.isEmpty()) {
                            alunoDao.excluir(local)
                        }
                    }
                }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao receber alunos do Firestore. UID=$uid", e)
            false
        }
    }

    suspend fun sincronizarAnamnesesAtribuidas(): Boolean {
        val firebaseUser = firebaseAuth.currentUser ?: return false
        val uid = firebaseUser.uid
        return try {
            val usuario = usuarioDao.buscarPorFirebaseUid(uid)
            if (
                usuario == null ||
                !usuario.ativo ||
                usuario.perfil != PERFIL_PROFESSOR
            ) {
                return false
            }
            if (database.syncOperationDao().listarPendentes().isNotEmpty()) {
                sincronizarAlunos()
            }
            sincronizarLeituraAlunos()
            val anamneseDao = database.anamneseAtribuidaDao()
            val perguntaDao = database.perguntaAnamneseAtribuidaDao()
            val alunoDao = database.alunoDao()
            var sucesso = true
            val alunosRemotos = firestore
                .collection(COLECAO_ALUNOS)
                .whereEqualTo("professorUid", uid)
                .get()
                .await()
            for (documentoAluno in alunosRemotos.documents) {
                try {
                    val alunoFirebaseId =
                        documentoAluno.getString("firebaseId") ?: documentoAluno.id
                    val alunoLocal = alunoDao.buscarPorFirebaseId(alunoFirebaseId) ?: continue
                    val atribuicoesRemotas = firestore
                        .collection(COLECAO_ALUNOS)
                        .document(alunoFirebaseId)
                        .collection("anamneses_atribuidas")
                        .get()
                        .await()
                    for (documento in atribuicoesRemotas.documents) {
                        try {
                            importarAnamneseRemota(
                                documento = documento,
                                alunoId = alunoLocal.id,
                                uidAutenticado = uid,
                                importarRespostas = true
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            sucesso = false
                            Log.e(TAG, "Erro ao importar atribuição ${documento.id}.", e)
                        }
                    }
                    val todasAtribAluno =
                        anamneseDao.listarTodasParaSincronizacaoDoProfessor(usuario.id)
                            .filter { it.alunoId == alunoLocal.id && !it.excluida && it.status == "RESPONDIDA" }
                            .sortedByDescending { it.updatedAtMillis }
                    val maisRecente = todasAtribAluno.firstOrNull()
                    if (maisRecente != null) {
                        val pergsRecente = perguntaDao.listarParaSincronizacao(maisRecente.id)
                        val respsRecente = database.respostaAnamneseDao()
                            .buscarTodasPorAnamneseDoAluno(maisRecente.id, alunoLocal.id)
                            .associate { it.perguntaAtribuidaId to it.resposta }
                        var objAtualizado = alunoLocal.objetivo
                        val condsNovas = linkedSetOf<String>()
                        val restsNovas = linkedSetOf<String>()

                        var leuCond = false
                        var leuRest = false
                        for (p in pergsRecente) {
                            val txt = p.texto.trim().lowercase(java.util.Locale.ROOT)
                            val resp = respsRecente[p.id]?.trim().orEmpty()
                            if (resp.isBlank()) continue
                            if (txt.contains("principal objetivo")) {
                                objAtualizado = resp.removePrefix("Outro:").trim()
                            } else if (txt.startsWith("condições de saúde") || txt.startsWith("condicoes de saude")) {
                                leuCond = true
                                if (!resp.equals(
                                        "Não",
                                        ignoreCase = true
                                    ) && resp != "SIM_ABERTO"
                                ) {
                                    val arr = runCatching { org.json.JSONArray(resp) }.getOrNull()
                                    if (arr != null) {
                                        for (i in 0 until arr.length()) {
                                            val item = arr.optString(i).removePrefix("Outro:")
                                                .removePrefix("Detalhes:").trim()
                                            if (item.isNotBlank() && !item.equals(
                                                    "Outro",
                                                    ignoreCase = true
                                                )
                                            ) {
                                                condsNovas.add(item)
                                            }
                                        }
                                    } else {
                                        condsNovas.add(resp)
                                    }
                                }
                            } else if (txt.startsWith("restrições físicas") || txt.startsWith("restricoes fisicas")) {
                                leuRest = true
                                if (!resp.equals(
                                        "Não",
                                        ignoreCase = true
                                    ) && resp != "SIM_ABERTO"
                                ) {
                                    val arr = runCatching { org.json.JSONArray(resp) }.getOrNull()
                                    if (arr != null) {
                                        for (i in 0 until arr.length()) {
                                            val item = arr.optString(i).removePrefix("Outro:")
                                                .removePrefix("Detalhes:").trim()
                                            if (item.isNotBlank() && !item.equals(
                                                    "Outro",
                                                    ignoreCase = true
                                                )
                                            ) {
                                                restsNovas.add(item)
                                            }
                                        }
                                    } else {
                                        restsNovas.add(resp)
                                    }
                                }
                            }
                        }
                        val condFinal =
                            if (leuCond) condsNovas.joinToString(", ") else alunoLocal.condicoes
                        val restFinal =
                            if (leuRest) restsNovas.joinToString(", ") else alunoLocal.restricoes
                        val alunoAtualizado = alunoLocal.copy(
                            objetivo = objAtualizado.ifBlank { alunoLocal.objetivo },
                            condicoes = condFinal,
                            restricoes = restFinal
                        )
                        if (alunoAtualizado != alunoLocal) {
                            alunoDao.atualizar(alunoAtualizado)
                            firestore.collection(COLECAO_ALUNOS)
                                .document(alunoFirebaseId)
                                .set(
                                    mapOf(
                                        "objetivo" to alunoAtualizado.objetivo,
                                        "condicoes" to alunoAtualizado.condicoes,
                                        "restricoes" to alunoAtualizado.restricoes
                                    ),
                                    SetOptions.merge()
                                )
                                .await()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    sucesso = false
                    Log.e(TAG, "Erro ao consultar atribuições do aluno ${documentoAluno.id}.", e)
                }
            }
            val anamneses = anamneseDao.listarTodasParaSincronizacaoDoProfessor(usuario.id)
            for (anamnese in anamneses) {
                try {
                    val aluno = alunoDao.buscarPorIdDireto(anamnese.alunoId) ?: continue
                    if (aluno.professorId != usuario.id) continue
                    val alunoFirebaseId = aluno.firebaseId?.takeIf { it.isNotBlank() } ?: continue
                    if (anamnese.excluida) {
                        val fbId = anamnese.firestoreId?.takeIf { it.isNotBlank() }
                        if (fbId != null) {
                            try {
                                firestore
                                    .collection(COLECAO_ALUNOS)
                                    .document(alunoFirebaseId)
                                    .collection("anamneses_atribuidas")
                                    .document(fbId)
                                    .delete()
                                    .await()
                            } catch (_: Exception) {
                            }
                        }
                        continue
                    }
                    val firestoreId = anamnese.firestoreId?.takeIf { it.isNotBlank() }
                        ?: UUID.randomUUID().toString().also {
                            anamneseDao.atualizarFirestoreId(
                                anamnese.id,
                                it,
                                System.currentTimeMillis()
                            )
                        }
                    val documentoAnamnese = firestore
                        .collection(COLECAO_ALUNOS)
                        .document(alunoFirebaseId)
                        .collection("anamneses_atribuidas")
                        .document(firestoreId)
                    val remotoExistente = documentoAnamnese.get().await()
                    if (!remotoExistente.exists()) {
                        val documentoAluno = firestore
                            .collection(COLECAO_ALUNOS)
                            .document(alunoFirebaseId)
                            .get()
                            .await()
                        if (!documentoAluno.exists() || documentoAluno.getString("professorUid") != uid) {
                            continue
                        }
                        val alunoAuthUid =
                            documentoAluno.getString("alunoAuthUid")?.takeIf { it.isNotBlank() }
                        val dados = hashMapOf<String, Any>(
                            "firestoreId" to firestoreId,
                            "professorUid" to uid,
                            "alunoFirebaseId" to alunoFirebaseId,
                            "nomeModelo" to anamnese.nomeModelo,
                            "profissionalResponsavel" to anamnese.profissionalResponsavel,
                            "identificadorExterno" to anamnese.identificadorExterno,
                            "excluida" to false,
                            "status" to anamnese.status,
                            "dataCriacao" to anamnese.dataCriacao,
                            "dataEnvio" to anamnese.dataEnvio,
                            "dataInicioResposta" to anamnese.dataInicioResposta,
                            "dataResposta" to anamnese.dataResposta,
                            "updatedAtMillis" to maxOf(
                                anamnese.updatedAtMillis,
                                System.currentTimeMillis()
                            )
                        )
                        if (alunoAuthUid != null) {
                            dados["alunoAuthUid"] = alunoAuthUid
                        }
                        val batch = firestore.batch()
                        batch.set(documentoAnamnese, dados, SetOptions.merge())
                        val perguntas = perguntaDao.listarParaSincronizacao(anamnese.id)
                        val perguntasRemotasSnap =
                            documentoAnamnese.collection("perguntas").get().await()
                        if (perguntasRemotasSnap.isEmpty && perguntas.isNotEmpty()) {
                            for (pergunta in perguntas) {
                                val perguntaFirestoreId =
                                    pergunta.firestoreId?.takeIf { it.isNotBlank() }
                                        ?: UUID.randomUUID().toString().also {
                                            perguntaDao.atribuirFirestoreId(pergunta.id, it)
                                        }
                                val dadosPergunta = hashMapOf(
                                    "firestoreId" to perguntaFirestoreId,
                                    "texto" to pergunta.texto,
                                    "tipoResposta" to pergunta.tipoResposta,
                                    "opcoes" to pergunta.opcoes,
                                    "obrigatoria" to pergunta.obrigatoria,
                                    "ordem" to pergunta.ordem
                                )
                                batch.set(
                                    documentoAnamnese.collection("perguntas")
                                        .document(perguntaFirestoreId),
                                    dadosPergunta,
                                    SetOptions.merge()
                                )
                            }
                        }
                        batch.commit().await()
                    } else {
                        val perguntas = perguntaDao.listarParaSincronizacao(anamnese.id)
                        val perguntasRemotasSnap =
                            documentoAnamnese.collection("perguntas").get().await()
                        if (perguntasRemotasSnap.isEmpty && perguntas.isNotEmpty()) {
                            val batchPergs = firestore.batch()
                            for (pergunta in perguntas) {
                                val perguntaFirestoreId =
                                    pergunta.firestoreId?.takeIf { it.isNotBlank() }
                                        ?: UUID.randomUUID().toString().also {
                                            perguntaDao.atribuirFirestoreId(pergunta.id, it)
                                        }
                                val dadosPergunta = hashMapOf(
                                    "firestoreId" to perguntaFirestoreId,
                                    "texto" to pergunta.texto,
                                    "tipoResposta" to pergunta.tipoResposta,
                                    "opcoes" to pergunta.opcoes,
                                    "obrigatoria" to pergunta.obrigatoria,
                                    "ordem" to pergunta.ordem
                                )
                                batchPergs.set(
                                    documentoAnamnese.collection("perguntas")
                                        .document(perguntaFirestoreId),
                                    dadosPergunta,
                                    SetOptions.merge()
                                )
                            }
                            batchPergs.commit().await()
                        }
                        val statusRemoto =
                            remotoExistente.getString("status") ?: anamnese.status
                        val statusCombinado = combinarStatus(anamnese.status, statusRemoto)
                        val remotoMillis = remotoExistente.getLong("updatedAtMillis") ?: 0L
                        if (anamnese.updatedAtMillis <= remotoMillis && statusCombinado == statusRemoto) {
                            continue
                        }
                        val dados = hashMapOf<String, Any>(
                            "nomeModelo" to anamnese.nomeModelo,
                            "profissionalResponsavel" to anamnese.profissionalResponsavel,
                            "identificadorExterno" to anamnese.identificadorExterno,
                            "status" to statusCombinado,
                            "dataEnvio" to escolherDataMaisCompleta(
                                anamnese.dataEnvio,
                                remotoExistente.getString("dataEnvio") ?: ""
                            ),
                            "dataInicioResposta" to escolherDataMaisCompleta(
                                anamnese.dataInicioResposta,
                                remotoExistente.getString("dataInicioResposta") ?: ""
                            ),
                            "dataResposta" to escolherDataMaisCompleta(
                                anamnese.dataResposta,
                                remotoExistente.getString("dataResposta") ?: ""
                            ),
                            "excluida" to false,
                            "updatedAtMillis" to maxOf(anamnese.updatedAtMillis, remotoMillis)
                        )
                        documentoAnamnese.set(dados, SetOptions.merge()).await()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    sucesso = false
                    Log.e(TAG, "Erro ao publicar anamnese ${anamnese.id}.", e)
                }
            }
            sucesso
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro na sincronização das anamneses do professor.", e)
            false
        }
    }

    suspend fun sincronizarModelosAnamnese(): Boolean {
        val firebaseUser = firebaseAuth.currentUser ?: return false
        val uid = firebaseUser.uid
        return try {
            val usuarioLocal = usuarioDao.buscarPorFirebaseUid(uid)
            if (
                usuarioLocal == null ||
                !usuarioLocal.ativo ||
                usuarioLocal.perfil != PERFIL_PROFESSOR
            ) {
                return false
            }
            val modeloDao = database.modeloAnamneseDao()
            val perguntaDao = database.perguntaModeloAnamneseDao()
            val colecao = firestore
                .collection("usuarios")
                .document(uid)
                .collection("modelos_anamnese")
            val modelosLocais = modeloDao.listarModelosParaSincronizacao(usuarioLocal.id)
            var sucesso = true
            for (modelo in modelosLocais) {
                try {
                    val firestoreId = modelo.firestoreId
                        ?: throw IllegalStateException("Modelo ${modelo.id} sem firestoreId.")
                    val documento = colecao.document(firestoreId)
                    val remoto = documento.get().await()
                    val remotoMillis = remoto.getLong("updatedAtMillis") ?: 0L
                    if (remoto.exists() && remotoMillis > modelo.updatedAtMillis) {
                        importarModeloRemoto(remoto, usuarioLocal.id, modeloDao, perguntaDao)
                        continue
                    }
                    if (remoto.exists() && remotoMillis == modelo.updatedAtMillis) {
                        continue
                    }
                    val perguntas =
                        perguntaDao.buscarPorModeloDoProfessor(modelo.id, usuarioLocal.id)
                    val perguntasRemotas = perguntas.map { item ->
                        hashMapOf(
                            "texto" to item.texto,
                            "tipoResposta" to item.tipoResposta,
                            "opcoes" to item.opcoes,
                            "obrigatoria" to item.obrigatoria,
                            "ordem" to item.ordem
                        )
                    }
                    val dados = hashMapOf(
                        "ownerUid" to uid,
                        "firestoreId" to firestoreId,
                        "nome" to modelo.nome,
                        "descricao" to modelo.descricao,
                        "categoria" to modelo.categoria,
                        "ativo" to modelo.ativo,
                        "dataCriacao" to modelo.dataCriacao,
                        "dataAtualizacao" to modelo.dataAtualizacao,
                        "updatedAtMillis" to modelo.updatedAtMillis,
                        "deleted" to modelo.excluido,
                        "deletedAtMillis" to modelo.deletedAtMillis,
                        "perguntas" to perguntasRemotas
                    )
                    documento.set(dados, SetOptions.merge()).await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    sucesso = false
                    Log.e(TAG, "Erro ao enviar modelo ${modelo.id}.", e)
                }
            }
            val resultado = colecao.get().await()
            for (documento in resultado.documents) {
                try {
                    val categoria = documento.getString("categoria")
                    if (
                        documento.getString("ownerUid") != uid ||
                        categoria !in setOf("PADRAO", "PERSONALIZADO")
                    ) {
                        continue
                    }
                    val firestoreId = documento.getString("firestoreId") ?: documento.id
                    val local = modeloDao.buscarPorFirestoreId(firestoreId)
                    val remotoMillis = documento.getLong("updatedAtMillis") ?: 0L
                    if (local == null || remotoMillis > local.updatedAtMillis) {
                        importarModeloRemoto(documento, usuarioLocal.id, modeloDao, perguntaDao)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    sucesso = false
                    Log.e(TAG, "Erro ao importar modelo ${documento.id}.", e)
                }
            }
            sucesso
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao sincronizar modelos.", e)
            false
        }
    }

    suspend fun sincronizarAnamnesesAtribuidasDoAluno(): Boolean =
        mutexSincronizacaoAluno.withLock { sincronizarAnamnesesAtribuidasDoAlunoInterno() }

    private suspend fun sincronizarAnamnesesAtribuidasDoAlunoInterno(): Boolean {
        val firebaseUser = firebaseAuth.currentUser ?: return false
        val uid = firebaseUser.uid
        return try {
            val usuario = usuarioDao.buscarPorFirebaseUid(uid)
            if (
                usuario == null ||
                !usuario.ativo ||
                usuario.perfil != PERFIL_ALUNO
            ) {
                Log.e(TAG, "Sincronização bloqueada: usuário não é aluno.")
                return false
            }
            val alunoId = usuario.alunoId ?: throw IllegalStateException("Usuário sem alunoId.")
            val aluno = database.alunoDao().buscarPorIdDireto(alunoId)
                ?: throw IllegalStateException("Aluno não encontrado no Room.")
            val alunoFirebaseId = aluno.firebaseId
                ?: throw IllegalStateException("Aluno sem firebaseId.")
            val documentoAluno = firestore
                .collection(COLECAO_ALUNOS)
                .document(alunoFirebaseId)
                .get()
                .await()
            if (!documentoAluno.exists()) {
                throw IllegalStateException("Cadastro remoto do aluno não encontrado.")
            }
            val emailAutenticado = firebaseUser.email
                ?: throw IllegalStateException("A conta Firebase do aluno não possui e-mail.")
            val professorUid = vincularContaAlunoNoFirestore(
                alunoFirebaseId = alunoFirebaseId,
                uid = uid,
                emailAutenticado = emailAutenticado
            )
            garantirAnamnesePadraoPrimeiroAcesso(
                alunoFirebaseId = alunoFirebaseId,
                professorUid = professorUid,
                alunoUid = uid
            )
            val objRemoto = documentoAluno.getString("objetivo") ?: ""
            val condicoesRemotas = documentoAluno.getString("condicoes") ?: ""
            val restricoesRemotas = documentoAluno.getString("restricoes") ?: ""
            if (
                aluno.objetivo != objRemoto ||
                aluno.condicoes != condicoesRemotas ||
                aluno.restricoes != restricoesRemotas
            ) {
                try {
                    firestore.collection(COLECAO_ALUNOS)
                        .document(alunoFirebaseId)
                        .set(
                            mapOf(
                                "objetivo" to aluno.objetivo,
                                "condicoes" to aluno.condicoes,
                                "restricoes" to aluno.restricoes
                            ),
                            SetOptions.merge()
                        )
                        .await()
                } catch (e: Exception) {
                    Log.e(TAG, "Erro ao sincronizar acompanhamento do aluno ${aluno.id}", e)
                }
            }
            val colecaoAnamneses = firestore
                .collection(COLECAO_ALUNOS)
                .document(alunoFirebaseId)
                .collection("anamneses_atribuidas")
            val resultado = colecaoAnamneses.get().await()
            var sucesso = true
            val idsRemotosAtivos = mutableSetOf<String>()
            for (documento in resultado.documents) {
                try {
                    if (documento.getString("professorUid") != professorUid) {
                        continue
                    }
                    val uidAtribuicao = documento.getString("alunoAuthUid")
                    if (!uidAtribuicao.isNullOrBlank() && uidAtribuicao != uid) {
                        continue
                    }
                    if (documento.getBoolean("excluida") == true) {
                        continue
                    }
                    val fbIdDoc = documento.getString("firestoreId") ?: documento.id
                    idsRemotosAtivos.add(fbIdDoc)
                    val anamneseLocalId = importarAnamneseRemota(
                        documento = documento,
                        alunoId = alunoId,
                        uidAutenticado = uid,
                        importarRespostas = true
                    )
                    val anamneseLocal = database
                        .anamneseAtribuidaDao()
                        .buscarPorFirestoreId(fbIdDoc)
                    if (anamneseLocal != null && !anamneseLocal.excluida) {
                        enviarRespostasLocaisDoAluno(
                            documento = documento,
                            anamneseFirestoreId = fbIdDoc,
                            anamneseLocalId = anamneseLocalId,
                            anamneseLocal = anamneseLocal,
                            alunoId = alunoId,
                            uid = uid
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    sucesso = false
                    Log.e(TAG, "Erro ao sincronizar anamnese do aluno: ${documento.id}", e)
                }
            }
            val anamnesesLocaisAluno =
                database.anamneseAtribuidaDao().listarTodasParaSincronizacaoDoAluno(alunoId)
            for (local in anamnesesLocaisAluno) {
                val fbIdLocal = local.firestoreId?.takeIf { it.isNotBlank() }
                if (fbIdLocal == null || fbIdLocal !in idsRemotosAtivos) {
                    database.respostaAnamneseDao().excluirPorAnamnese(local.id)
                    database.anamneseAtribuidaDao().excluirLogicamenteDoAluno(
                        id = local.id,
                        alunoId = alunoId,
                        updatedAtMillis = System.currentTimeMillis()
                    )
                }
            }
            sucesso
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro geral na sincronização das anamneses do aluno.", e)
            false
        }
    }

    suspend fun sincronizarTreinos(): Boolean {
        val firebaseUser = firebaseAuth.currentUser ?: return false
        val uid = firebaseUser.uid
        return try {
            val usuario = usuarioDao.buscarPorFirebaseUid(uid) ?: return false
            if (!usuario.ativo || usuario.perfil != PERFIL_PROFESSOR) return false
            val treinoDao = database.treinoDao()
            val alunoDao = database.alunoDao()
            val alunosLocais = alunoDao.listarAlunosDoProfessorDireto(usuario.id)
            val todosTreinosLocais = treinoDao.listarTreinosDoProfessor(usuario.id).first()
                .sortedBy { it.id }
// 1. Envia treinos locais criados/alterados pelo professor para o Firestore
            for (treino in todosTreinosLocais) {
                val aluno = alunosLocais.firstOrNull { it.id == treino.alunoId } ?: continue
                val alunoFbId = aluno.firebaseId?.takeIf { it.isNotBlank() } ?: continue
                val treinoDocId = "treino_${treino.id}"
                val docRef = firestore.collection(COLECAO_ALUNOS)
                    .document(alunoFbId)
                    .collection("treinos")
                    .document(treinoDocId)
                val exercicios: List<ExercicioEntity> =
                    treinoDao.listarExerciciosDoProfessor(treino.id, usuario.id).first()
                val listaExerciciosMap = exercicios.map { ex ->
                    hashMapOf(
                        "nome" to ex.nome,
                        "series" to ex.series,
                        "repeticoes" to ex.repeticoes,
                        "carga" to ex.carga,
                        "observacoes" to ex.observacoes,
                        "ordem" to ex.ordem,
                        "videoTipo" to ex.videoTipo,
                        "videoUrl" to if (ex.videoTipo == "LINK") ex.videoUrl else "",
                        "videoNome" to ex.videoNome
                    )
                }
                val remoto = docRef.get().await()
                val nomeRemoto = remoto.getString("nome") ?: ""
                val inicioRemoto = remoto.getString("dataInicio") ?: ""
                val fimRemoto = remoto.getString("dataFim") ?: ""
                val descRemota = remoto.getString("descricao") ?: ""
                val obsRemota = remoto.getString("observacoes") ?: ""
                val exRemotosBruto = remoto.get("exercicios")
                val exRemotosLista = if (exRemotosBruto is List<Any?>) exRemotosBruto else null
                val alunoUpdatedMillis = remoto.getLong("alunoUpdatedAtMillis") ?: 0L
// Se o aluno atualizou carga/observação remotamente, puxa primeiro para o banco local
                if (remoto.exists() && alunoUpdatedMillis > 0L && exRemotosLista != null && exRemotosLista.size == exercicios.size) {
                    exRemotosLista.forEachIndexed { idx, item ->
                        val mapa = item as? Map<String, Any?> ?: return@forEachIndexed
                        val exLocal = exercicios.getOrNull(idx) ?: return@forEachIndexed
                        val cargaRem = mapa["carga"] as? String ?: exLocal.carga
                        val obsRem = mapa["observacoes"] as? String ?: exLocal.observacoes
                        if (cargaRem != exLocal.carga || obsRem != exLocal.observacoes) {
                            treinoDao.atualizarExercicio(
                                exLocal.copy(carga = cargaRem, observacoes = obsRem)
                            )
                        }
                    }
                    docRef.update("alunoUpdatedAtMillis", 0L).await()
                    continue
                }
                val mudouExercicios = exRemotosLista == null ||
                        exRemotosLista.size != exercicios.size ||
                        exercicios.indices.any { i ->
                            val m = exRemotosLista[i] as? Map<*, *> ?: return@any true
                            val ex = exercicios[i]
                            (m["nome"] as? String) != ex.nome ||
                                    (m["series"] as? String) != ex.series ||
                                    (m["repeticoes"] as? String) != ex.repeticoes ||
                                    (m["carga"] as? String) != ex.carga ||
                                    (m["observacoes"] as? String) != ex.observacoes ||
                                    ((m["ordem"] as? Number)?.toInt() ?: i) != ex.ordem ||
                                    (m["videoTipo"] as? String) != ex.videoTipo ||
                                    (m["videoUrl"] as? String) != (if (ex.videoTipo == "LINK") ex.videoUrl else "")
                        }
                if (!remoto.exists() ||
                    nomeRemoto != treino.nome ||
                    inicioRemoto != treino.dataInicio ||
                    fimRemoto != treino.dataFim ||
                    descRemota != treino.descricao ||
                    obsRemota != treino.observacoes ||
                    mudouExercicios
                ) {
                    val dadosTreino = hashMapOf<String, Any>(
                        "professorUid" to uid,
                        "alunoFirebaseId" to alunoFbId,
                        "localTreinoId" to treino.id,
                        "nome" to treino.nome,
                        "descricao" to treino.descricao,
                        "dataInicio" to treino.dataInicio,
                        "dataFim" to treino.dataFim,
                        "observacoes" to treino.observacoes,
                        "exercicios" to listaExerciciosMap,
                        "professorUpdatedAtMillis" to System.currentTimeMillis()
                    )
                    docRef.set(dadosTreino, SetOptions.merge()).await()
                }
            }
// 2. Baixa treinos do Firestore (ex: após reinstalação ou alteração em outro aparelho do professor)
            val alunosRemotos = firestore.collection(COLECAO_ALUNOS)
                .whereEqualTo("professorUid", uid)
                .get()
                .await()
            for (docAluno in alunosRemotos.documents) {
                val alunoFbId = docAluno.getString("firebaseId") ?: docAluno.id
                val alunoLocal = alunoDao.buscarPorFirebaseId(alunoFbId) ?: continue
                val treinosAtuaisAluno = treinoDao.listarTreinosDoAluno(alunoLocal.id).first()
                val treinosRemotos = firestore.collection(COLECAO_ALUNOS)
                    .document(alunoFbId)
                    .collection("treinos")
                    .get()
                    .await()
                for (docTreino in treinosRemotos.documents) {
                    val nomeRemoto = docTreino.getString("nome") ?: continue
                    val inicioRemoto = docTreino.getString("dataInicio") ?: ""
                    val fimRemoto = docTreino.getString("dataFim") ?: ""
                    val descRemota = docTreino.getString("descricao") ?: ""
                    val obsRemota = docTreino.getString("observacoes") ?: ""
                    val localTreinoIdDoc = docTreino.getLong("localTreinoId") ?: 0L
                    val exBruto = docTreino.get("exercicios")
                    val exList = if (exBruto is List<Any?>) exBruto else emptyList<Any?>()
                    val treinoLocalExistente = treinosAtuaisAluno.firstOrNull {
                        (localTreinoIdDoc > 0L && it.id == localTreinoIdDoc) ||
                                (it.nome.trim() == nomeRemoto.trim() && it.dataInicio.trim() == inicioRemoto.trim())
                    }
                    if (treinoLocalExistente == null) {
                        val novoTreinoId = treinoDao.inserirTreino(
                            TreinoEntity(
                                alunoId = alunoLocal.id,
                                nome = nomeRemoto,
                                descricao = descRemota,
                                dataInicio = inicioRemoto,
                                dataFim = fimRemoto,
                                observacoes = obsRemota
                            )
                        )
                        exList.forEachIndexed { idx, item ->
                            val mapa = item as? Map<String, Any?> ?: return@forEachIndexed
                            treinoDao.inserirExercicio(
                                ExercicioEntity(
                                    treinoId = novoTreinoId,
                                    nome = mapa["nome"] as? String ?: "",
                                    series = mapa["series"] as? String ?: "3",
                                    repeticoes = mapa["repeticoes"] as? String ?: "12",
                                    carga = mapa["carga"] as? String ?: "",
                                    observacoes = mapa["observacoes"] as? String ?: "",
                                    ordem = (mapa["ordem"] as? Number)?.toInt() ?: idx,
                                    videoTipo = mapa["videoTipo"] as? String ?: "",
                                    videoUrl = mapa["videoUrl"] as? String ?: "",
                                    videoNome = mapa["videoNome"] as? String ?: ""
                                )
                            )
                        }
                    } else {
                        val alunoUpd = docTreino.getLong("alunoUpdatedAtMillis") ?: 0L
                        val exLocais = treinoDao.listarExerciciosDoProfessor(
                            treinoLocalExistente.id,
                            usuario.id
                        ).first()
                        if (alunoUpd > 0L && exList.size == exLocais.size) {
                            exList.forEachIndexed { idx, item ->
                                val mapa = item as? Map<String, Any?> ?: return@forEachIndexed
                                val exLocal = exLocais.getOrNull(idx) ?: return@forEachIndexed
                                val cargaRem = mapa["carga"] as? String ?: exLocal.carga
                                val obsRem = mapa["observacoes"] as? String ?: exLocal.observacoes
                                if (cargaRem != exLocal.carga || obsRem != exLocal.observacoes) {
                                    treinoDao.atualizarExercicio(
                                        exLocal.copy(carga = cargaRem, observacoes = obsRem)
                                    )
                                }
                            }
                            docTreino.reference.update("alunoUpdatedAtMillis", 0L).await()
                        }
                    }
                }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao sincronizar treinos.", e)
            false
        }
    }

    suspend fun excluirTreinoRemoto(treino: TreinoEntity) {
        val aluno = database.alunoDao().buscarPorIdDireto(treino.alunoId) ?: return
        val alunoFbId = aluno.firebaseId?.takeIf { it.isNotBlank() } ?: return
        val colecaoTreinos = FirebaseFirestore.getInstance()
            .collection("alunos")
            .document(alunoFbId)
            .collection("treinos")
        val snap = colecaoTreinos.get().await()
        for (doc in snap.documents) {
            val nomeDoc = doc.getString("nome").orEmpty().trim()
            val inicioDoc = doc.getString("dataInicio").orEmpty().trim()
            if (nomeDoc.equals(treino.nome.trim(), ignoreCase = true) &&
                (inicioDoc.isBlank() || inicioDoc == treino.dataInicio.trim())
            ) {
                doc.reference.delete().await()
            }
        }
    }

    suspend fun excluirTreinoRemotoPorId(treino: TreinoEntity) {
        val aluno = database.alunoDao().buscarPorIdDireto(treino.alunoId) ?: return
        val alunoFbId = aluno.firebaseId?.takeIf { it.isNotBlank() } ?: return
        val colecaoTreinos = FirebaseFirestore.getInstance()
            .collection("alunos")
            .document(alunoFbId)
            .collection("treinos")
        val idDocAntigo = "treino_${treino.id}"
        colecaoTreinos.document(idDocAntigo).delete().await()

        val idsDocsVivos = database.treinoDao().listarTreinosDoAluno(treino.alunoId).first()
            .filter { it.id != treino.id }
            .map { "treino_${it.id}" }
            .toSet()
        val snap = colecaoTreinos.get().await()
        for (doc in snap.documents) {
            if (doc.id == idDocAntigo || doc.id in idsDocsVivos || doc.id.startsWith("treino_")) continue
            val nomeDoc = doc.getString("nome").orEmpty().trim()
            val inicioDoc = doc.getString("dataInicio").orEmpty().trim()
            if (nomeDoc.equals(treino.nome.trim(), ignoreCase = true) &&
                inicioDoc == treino.dataInicio.trim()
            ) {
                doc.reference.delete().await()
            }
        }
    }

    suspend fun sincronizarCatalogoComFirestore(context: android.content.Context): Boolean =
        sincronizarCatalogoExercicios(context)

    /**
     * Sincroniza exercícios personalizados, categorias customizadas e links de vídeos
     * do catálogo do professor sem nunca sobrescrever dados locais com coleções vazias.
     */
    suspend fun sincronizarCatalogoExercicios(context: android.content.Context): Boolean {
        val firebaseUser = firebaseAuth.currentUser ?: return false
        val uid = firebaseUser.uid

        return try {
            val usuario = usuarioDao.buscarPorFirebaseUid(uid) ?: return false
            if (!usuario.ativo || usuario.perfil != PERFIL_PROFESSOR) return false

            val docRef = firestore.collection("usuarios")
                .document(uid)
                .collection("catalogo_exercicios")
                .document("config")

            val prefsCat = context.getSharedPreferences(
                "fitcare_catalogo_exercicios",
                android.content.Context.MODE_PRIVATE
            )
            val prefsCategorias = context.getSharedPreferences(
                "fitcare_catalogo_categorias_prof",
                android.content.Context.MODE_PRIVATE
            )
            val prefsVideos = context.getSharedPreferences(
                "fitcare_catalogo_videos_prof",
                android.content.Context.MODE_PRIVATE
            )

            val personalizadosLocais = runCatching {
                val arr = org.json.JSONArray(prefsCat.getString("personalizados", "[]") ?: "[]")
                (0 until arr.length()).mapNotNull {
                    arr.optString(it).takeIf { s -> s.isNotBlank() }
                }.toMutableSet()
            }.getOrDefault(mutableSetOf())

            val ocultosLocais = runCatching {
                val arr = org.json.JSONArray(prefsCat.getString("ocultos", "[]") ?: "[]")
                (0 until arr.length()).mapNotNull {
                    arr.optString(it).takeIf { s -> s.isNotBlank() }
                }.toMutableSet()
            }.getOrDefault(mutableSetOf())

            val categoriasLocais = prefsCategorias.all
                .mapNotNull { (k, v) -> (v as? String)?.let { k to it } }
                .toMap()
                .toMutableMap()

            val videosLocais = prefsVideos.all
                .mapNotNull { (k, v) ->
                    (v as? String)?.takeIf { !it.startsWith("/") }?.let { k to it }
                }
                .toMap()
                .toMutableMap()

            // Relógio corrigido pelo servidor: os carimbos abaixo não dependem da hora do aparelho.
            RelogioServidor.sincronizar(context)
            val snap = docRef.get().await()
            val tsLocal = prefsCat.getLong("atualizadoEm", 0L)
            val tsRemoto = if (snap.exists()) (snap.getLong("updatedAtMillis") ?: 0L) else 0L

            var persRemotos = emptyList<String>()
            var ocultosRemotos = emptyList<String>()
            var catRemotas = emptyMap<String, String>()
            var vidRemotos = emptyMap<String, String>()
            if (snap.exists()) {
                persRemotos =
                    (snap.get("personalizados") as? List<*>)?.mapNotNull { it as? String }
                        ?: emptyList()
                ocultosRemotos =
                    (snap.get("ocultos") as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
                catRemotas = (snap.get("categorias") as? Map<*, *>)
                    ?.mapNotNull { (k, v) -> if (k is String && v is String) k to v else null }
                    ?.toMap() ?: emptyMap()
                vidRemotos = (snap.get("videos") as? Map<*, *>)
                    ?.mapNotNull { (k, v) -> if (k is String && v is String && v.isNotBlank()) k to v else null }
                    ?.toMap() ?: emptyMap()
            }
            val remotoVazio = persRemotos.isEmpty() && ocultosRemotos.isEmpty() &&
                    catRemotas.isEmpty() && vidRemotos.isEmpty()
            val localTemDados = personalizadosLocais.isNotEmpty() || ocultosLocais.isNotEmpty() ||
                    categoriasLocais.isNotEmpty() || videosLocais.isNotEmpty()

            // Carimbo que será gravado na nuvem (null = não enviar nada).
            var tsParaEnviar: Long? = null

            when {
                // Sem documento remoto: envia o que existe localmente.
                !snap.exists() -> {
                    tsParaEnviar = if (tsLocal > 0L) tsLocal else RelogioServidor.agora(context)
                }

                // Aparelho ainda sem carimbo (dados antigos): mescla uma vez, sem apagar nada local.
                tsLocal == 0L -> {
                    personalizadosLocais.addAll(persRemotos)
                    ocultosLocais.addAll(ocultosRemotos)
                    ocultosLocais.removeAll { o ->
                        personalizadosLocais.any { it.equals(o, ignoreCase = true) }
                    }
                    for ((k, v) in catRemotas) {
                        if (!categoriasLocais.containsKey(k) && v.isNotBlank()) categoriasLocais[k] = v
                    }
                    for ((k, v) in vidRemotos) {
                        if (videosLocais[k].isNullOrBlank() && v.isNotBlank()) videosLocais[k] = v
                    }
                    prefsCat.edit()
                        .putString("personalizados", org.json.JSONArray(personalizadosLocais.toList()).toString())
                        .putString("ocultos", org.json.JSONArray(ocultosLocais.toList()).toString())
                        .apply()
                    prefsCategorias.edit().apply {
                        categoriasLocais.forEach { (k, v) -> putString(k, v) }
                        apply()
                    }
                    prefsVideos.edit().apply {
                        videosLocais.forEach { (k, v) -> putString(k, v) }
                        apply()
                    }
                    tsParaEnviar = RelogioServidor.agora(context)
                }

                // Nuvem mais recente: adota a nuvem por inteiro (inclusive exclusões).
                tsRemoto > tsLocal && !(remotoVazio && localTemDados) -> {
                    personalizadosLocais.clear(); personalizadosLocais.addAll(persRemotos)
                    ocultosLocais.clear(); ocultosLocais.addAll(ocultosRemotos)
                    ocultosLocais.removeAll { o ->
                        personalizadosLocais.any { it.equals(o, ignoreCase = true) }
                    }
                    categoriasLocais.clear(); categoriasLocais.putAll(catRemotas.filterValues { it.isNotBlank() })

                    prefsCat.edit()
                        .putString("personalizados", org.json.JSONArray(personalizadosLocais.toList()).toString())
                        .putString("ocultos", org.json.JSONArray(ocultosLocais.toList()).toString())
                        .putLong("atualizadoEm", tsRemoto)
                        .apply()
                    prefsCategorias.edit().apply {
                        clear()
                        categoriasLocais.forEach { (k, v) -> putString(k, v) }
                        apply()
                    }
                    // Mantém vídeos que são arquivos locais deste aparelho (não sincronizáveis).
                    prefsVideos.edit().apply {
                        prefsVideos.all.forEach { (k, v) ->
                            if (!(v is String && v.startsWith("/"))) remove(k)
                        }
                        vidRemotos.forEach { (k, v) -> putString(k, v) }
                        apply()
                    }
                    videosLocais.clear(); videosLocais.putAll(vidRemotos)
                }

                // Local mais recente (ou nuvem vazia suspeita): envia o local.
                tsLocal > tsRemoto || (remotoVazio && localTemDados) -> {
                    tsParaEnviar = if (tsLocal > 0L) tsLocal else RelogioServidor.agora(context)
                }

                // Mesmo carimbo: já está sincronizado.
                else -> Unit
            }

            val ts = tsParaEnviar
            if (ts != null) {
                prefsCat.edit().putLong("atualizadoEm", ts).apply()
                val payload = hashMapOf<String, Any>(
                    "personalizados" to personalizadosLocais.toList(),
                    "ocultos" to ocultosLocais.toList(),
                    "categorias" to categoriasLocais,
                    "videos" to videosLocais,
                    "updatedAtMillis" to ts
                )
                // Sem merge: com merge, chaves removidas de categorias/vídeos continuariam na nuvem.
                docRef.set(payload).await()
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao sincronizar catálogo de exercícios.", e)
            false
        }
    }

    /**
     * Executa a sincronização completa do professor (Alunos, Catálogo, Biblioteca, Modelos, Anamneses, Treinos, Eventos e Notificações).
     */
    suspend fun sincronizarTudoProfessor(context: android.content.Context): Boolean =
        mutexSincronizacaoProfessor.withLock {
            val r1 = sincronizarAlunos()
            val r2 = sincronizarLeituraAlunos()
            val r3 = sincronizarCatalogoExercicios(context)
            val r4 = try {
                br.com.icaros.fitcare.BibliotecaProgramasStorage.sincronizarBibliotecaComFirestore(
                    context
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            val r5 = sincronizarModelosAnamnese()
            val r6 = sincronizarAnamnesesAtribuidas()
            // Leva para os treinos os vídeos do catálogo que ainda não estavam neles (para o aluno também ver)
            try {
                CatalogoExerciciosStorage.propagarVideosParaTreinos(context)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            val r7 = sincronizarTreinos()
            val r8 = sincronizarEventosAlunosProfessor(context)
            val r9 = sincronizarNotificacoesLidasProfessor(context)
            r1 && r2 && r3 && r4 && r5 && r6 && r7 && r8 && r9
        }


    suspend fun sincronizarEventosAlunosProfessor(context: android.content.Context): Boolean {
        val firebaseUser = firebaseAuth.currentUser ?: return false
        val uid = firebaseUser.uid
        return try {
            val usuario = usuarioDao.buscarPorFirebaseUid(uid) ?: return false
            if (!usuario.ativo || usuario.perfil != PERFIL_PROFESSOR) return false
            val alunoDao = database.alunoDao()
            val storage = EventoAlunoStorage(context)
            val idsJaImportados = storage.listarTodos().map { it.id }.toSet()
            val alunosRemotos = firestore.collection(COLECAO_ALUNOS)
                .whereEqualTo("professorUid", uid)
                .get()
                .await()
            for (docAluno in alunosRemotos.documents) {
                val alunoFbId = docAluno.getString("firebaseId") ?: docAluno.id
                val alunoLocal = alunoDao.buscarPorFirebaseId(alunoFbId) ?: continue
                val eventosRemotos = firestore.collection(COLECAO_ALUNOS)
                    .document(alunoFbId)
                    .collection("eventos_aluno")
                    .get()
                    .await()
                for (docEv in eventosRemotos.documents) {
                    val evId = docEv.getLong("id") ?: docEv.id.toLongOrNull() ?: continue
                    if (evId in idsJaImportados) continue
                    storage.inserir(
                        EventoAluno(
                            id = evId,
                            alunoId = alunoLocal.id,
                            tipo = docEv.getString("tipo") ?: "Treino",
                            data = docEv.getString("data") ?: "",
                            titulo = docEv.getString("titulo") ?: "",
                            descricao = docEv.getString("descricao") ?: "",
                            intensidade = if (docEv.contains("intensidade") && docEv.get("intensidade") != null) {
                                (docEv.getLong("intensidade") ?: 0L).toInt()
                            } else null,
                            localizacao = docEv.getString("localizacao") ?: "",
                            momentoOcorrencia = docEv.getString("momentoOcorrencia") ?: "",
                            relacaoTreinamento = docEv.getString("relacaoTreinamento") ?: "",
                            limitacoes = docEv.getString("limitacoes") ?: "",
                            proximaAvaliacao = docEv.getString("proximaAvaliacao") ?: "",
                            contatoAcao = docEv.getString("contatoAcao") ?: ""
                        )
                    )
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao sincronizar eventos dos alunos.", e)
            false
        }
    }

    /**
     * Monitora em tempo real os eventos enviados pelos alunos (treinos concluídos e relatos de dor)
     * para refletir imediatamente no calendário e nos indicadores do professor.
     */
    fun iniciarMonitoramentoEventosProfessor(
        scope: CoroutineScope,
        context: android.content.Context,
        professorUid: String,
        onNovoEventoRecebido: () -> Unit
    ): ListenerRegistration? {
        if (professorUid.isBlank()) return null
        val regs = mutableListOf<ListenerRegistration>()
        var jobDebounce: Job? = null

        val regAlunos = firestore.collection(COLECAO_ALUNOS)
            .whereEqualTo("professorUid", professorUid)
            .addSnapshotListener { snapAlunos, err ->
                if (err != null || snapAlunos == null) return@addSnapshotListener
                for (docAl in snapAlunos.documents) {
                    val regEv = docAl.reference.collection("eventos_aluno")
                        .addSnapshotListener { snapEv, errEv ->
                            if (errEv != null || snapEv == null || snapEv.metadata.hasPendingWrites()) return@addSnapshotListener
                            jobDebounce?.cancel()
                            jobDebounce = scope.launch(Dispatchers.IO) {
                                delay(800L)
                                if (sincronizarEventosAlunosProfessor(context)) {
                                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                                        onNovoEventoRecebido()
                                    }
                                }
                            }
                        }
                    regs.add(regEv)
                }
            }
        regs.add(regAlunos)
        return ListenerRegistration {
            regs.forEach { runCatching { it.remove() } }
            jobDebounce?.cancel()
        }
    }

    suspend fun sincronizarTreinosDoAluno(): Boolean =
        mutexSyncTreinosAluno.withLock { executarSincronizacaoTreinosDoAluno() }

    private suspend fun executarSincronizacaoTreinosDoAluno(): Boolean {
        val firebaseUser = firebaseAuth.currentUser ?: return false
        val uid = firebaseUser.uid
        return try {
            val usuario = usuarioDao.buscarPorFirebaseUid(uid) ?: return false
            if (!usuario.ativo || usuario.perfil != PERFIL_ALUNO) return false
            val alunoId = usuario.alunoId ?: return false
            val aluno = database.alunoDao().buscarPorIdDireto(alunoId) ?: return false
            val alunoFbId = aluno.firebaseId?.takeIf { it.isNotBlank() } ?: return false
            val treinoDao = database.treinoDao()
            val treinosRemotos = firestore.collection(COLECAO_ALUNOS)
                .document(alunoFbId)
                .collection("treinos")
                .get()
                .await()
            val treinosLocais = treinoDao.listarTreinosDoAluno(alunoId).first()
            val chavesRemotasAtivas = mutableSetOf<String>()
            for (docTreino in treinosRemotos.documents) {
                val nomeRemoto = docTreino.getString("nome") ?: continue
                val inicioRemoto = docTreino.getString("dataInicio") ?: ""
                val fimRemoto = docTreino.getString("dataFim") ?: ""
                val descRemota = docTreino.getString("descricao") ?: ""
                val obsRemota = docTreino.getString("observacoes") ?: ""
                chavesRemotasAtivas.add("${nomeRemoto.trim()}|${inicioRemoto.trim()}")
                val exBruto = docTreino.get("exercicios")
                val exList = if (exBruto is List<Any?>) exBruto else emptyList<Any?>()
                val existente = treinosLocais.firstOrNull {
                    it.nome.trim() == nomeRemoto.trim() && it.dataInicio.trim() == inicioRemoto.trim()
                }
                val treinoLocalId = if (existente == null) {
                    treinoDao.inserirTreino(
                        TreinoEntity(
                            alunoId = alunoId,
                            nome = nomeRemoto,
                            descricao = descRemota,
                            dataInicio = inicioRemoto,
                            dataFim = fimRemoto,
                            observacoes = obsRemota
                        )
                    )
                } else {
                    if (existente.descricao != descRemota || existente.dataFim != fimRemoto || existente.observacoes != obsRemota) {
                        treinoDao.atualizarTreino(
                            existente.copy(
                                descricao = descRemota,
                                dataFim = fimRemoto,
                                observacoes = obsRemota
                            )
                        )
                    }
                    existente.id
                }
                val exLocaisAtuais =
                    treinoDao.listarExerciciosDoAluno(treinoLocalId, alunoId).first()
                val precisaAtualizarExercicios = exLocaisAtuais.size != exList.size ||
                        exList.indices.any { idx ->
                            val mapa = exList[idx] as? Map<*, *> ?: return@any true
                            val local = exLocaisAtuais[idx]
                            (mapa["nome"] as? String ?: "") != local.nome ||
                                    (mapa["series"] as? String ?: "") != local.series ||
                                    (mapa["repeticoes"] as? String ?: "") != local.repeticoes ||
                                    (mapa["observacoes"] as? String ?: "") != local.observacoes ||
                                    (mapa["videoUrl"] as? String ?: "") != local.videoUrl
                        }
                if (precisaAtualizarExercicios) {
                    treinoDao.excluirExerciciosDoTreino(treinoLocalId)
                    exList.forEachIndexed { idx, item ->
                        val mapa = item as? Map<String, Any?> ?: return@forEachIndexed
                        treinoDao.inserirExercicio(
                            ExercicioEntity(
                                treinoId = treinoLocalId,
                                nome = mapa["nome"] as? String ?: "",
                                series = mapa["series"] as? String ?: "3",
                                repeticoes = mapa["repeticoes"] as? String ?: "12",
                                carga = mapa["carga"] as? String ?: "",
                                observacoes = mapa["observacoes"] as? String ?: "",
                                ordem = (mapa["ordem"] as? Number)?.toInt() ?: idx,
                                videoTipo = mapa["videoTipo"] as? String ?: "",
                                videoUrl = mapa["videoUrl"] as? String ?: "",
                                videoNome = mapa["videoNome"] as? String ?: ""
                            )
                        )
                    }
                }
            }
// Só limpa obsoletos se o servidor retornou documentos ou se realmente não há mais treinos lá (sem erro de rede)
            val vistosLocais = mutableSetOf<String>()
            for (local in treinoDao.listarTreinosDoAluno(alunoId).first()) {
                val chaveLocal = "${local.nome.trim()}|${local.dataInicio.trim()}"
                if (chaveLocal !in chavesRemotasAtivas || !vistosLocais.add(chaveLocal)) {
                    treinoDao.excluirExerciciosDoTreino(local.id)
                    treinoDao.excluirTreino(local)
                }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao sincronizar treinos na área do aluno.", e)
            false
        }
    }

    suspend fun atualizarExercicioDoAlunoNoFirestore(
        alunoId: Long,
        treino: TreinoEntity,
        exerciciosAtualizados: List<ExercicioEntity>
    ): Boolean {

        return try {
            val aluno = database.alunoDao().buscarPorIdDireto(alunoId) ?: return false
            val alunoFbId = aluno.firebaseId?.takeIf { it.isNotBlank() } ?: return false
            val snapTreinos = firestore.collection(COLECAO_ALUNOS)
                .document(alunoFbId)
                .collection("treinos")
                .whereEqualTo("nome", treino.nome)
                .whereEqualTo("dataInicio", treino.dataInicio)
                .get()
                .await()
            val docTreino = snapTreinos.documents.firstOrNull() ?: return false
            val listaMap = exerciciosAtualizados.map { ex ->
                hashMapOf(
                    "nome" to ex.nome,
                    "series" to ex.series,
                    "repeticoes" to ex.repeticoes,
                    "carga" to ex.carga,
                    "observacoes" to ex.observacoes,
                    "ordem" to ex.ordem,
                    "videoTipo" to ex.videoTipo,
                    "videoUrl" to ex.videoUrl,
                    "videoNome" to ex.videoNome
                )
            }
            docTreino.reference.update(
                mapOf(
                    "exercicios" to listaMap,
                    "alunoUpdatedAtMillis" to System.currentTimeMillis()
                )
            ).await()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao enviar carga/observação do aluno para o Firestore.", e)
            false
        }
    }

    private suspend fun garantirAnamnesePadraoPrimeiroAcesso(
        alunoFirebaseId: String,
        professorUid: String,
        alunoUid: String
    ) {
        val colecaoAnamneses = firestore
            .collection(COLECAO_ALUNOS)
            .document(alunoFirebaseId)
            .collection("anamneses_atribuidas")
        val anamneseFbId = "padrao_inicial_$alunoFirebaseId"
        val docAnamnese = colecaoAnamneses.document(anamneseFbId)
        val snapPadrao = docAnamnese.get().await()
        val padraoJaExiste = snapPadrao.exists()
        if (padraoJaExiste) {
            if (snapPadrao.getString("status") == "RESPONDIDA") return
        } else {
            val existentes = colecaoAnamneses.get().await()
            if (!existentes.isEmpty) return
        }
        val hojeStr = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("pt", "BR"))
            .format(java.util.Date())
        val agoraMs = System.currentTimeMillis()
        val opcoesCondicoesJson = org.json.JSONArray().apply {
            listOf(
                "Hipertensão",
                "Diabetes",
                "Dor lombar",
                "Dor no joelho",
                "Dor no ombro",
                "Problema cardíaco",
                "Outro"
            ).forEach { put(it) }
        }.toString()
        val opcoesRestricoesJson = org.json.JSONArray().apply {
            listOf(
                "Evitar exercícios de alto impacto",
                "Evitar agachamentos profundos",
                "Limitar cargas elevadas",
                "Evitar exercícios acima da cabeça",
                "Limitar amplitude de movimento",
                "Outro"
            ).forEach { put(it) }
        }.toString()
        val opcoesFrequenciaJson = org.json.JSONArray().apply {
            listOf(
                "Não pratico atualmente",
                "1 a 2 vezes por semana",
                "3 a 4 vezes por semana",
                "5 ou mais vezes por semana"
            ).forEach { put(it) }
        }.toString()
        val opcoesDiasSemanaJson = org.json.JSONArray().apply {
            listOf(
                "Segunda-feira",
                "Terça-feira",
                "Quarta-feira",
                "Quinta-feira",
                "Sexta-feira",
                "Sábado",
                "Domingo"
            ).forEach { put(it) }
        }.toString()
        val perguntasPadrao = listOf(
            Triple("Qual é o seu principal objetivo com o treinamento?", "TEXTO", ""),
            Triple(
                "Condições de saúde ou dores articulares",
                "SIM_NAO_CHECKBOX",
                opcoesCondicoesJson
            ),
            Triple(
                "Restrições físicas ou limitações de exercício",
                "SIM_NAO_CHECKBOX",
                opcoesRestricoesJson
            ),
            Triple("Você pratica atividade física atualmente?", "SIM_NAO", ""),
            Triple(
                "Com que frequência pratica atividade física?",
                "MULTIPLA_ESCOLHA",
                opcoesFrequenciaJson
            ),
            Triple("Possui alguma lesão ou limitação física?", "SIM_NAO_TEXTO", ""),
            Triple("Utiliza algum medicamento?", "SIM_NAO_TEXTO", ""),
            Triple(
                "Qual é a sua disponibilidade semanal para treinar?",
                "CHECKBOX",
                opcoesDiasSemanaJson
            ),
            Triple("Existe alguma informação adicional que gostaria de compartilhar?", "TEXTO", "")
        )
        val obrigatoriasIdx = setOf(0, 1, 2, 3, 4, 5, 7)
        val colecaoPerguntas = docAnamnese.collection("perguntas")
        val idsPerguntasExistentes = if (padraoJaExiste) {
            colecaoPerguntas.get().await().documents.map { it.id }.toSet()
        } else {
            emptySet<String>()
        }

        val lote = firestore.batch()
        var gravacoes = 0
        if (!padraoJaExiste) {
            lote.set(
                docAnamnese,
                hashMapOf<String, Any>(
                    "firestoreId" to anamneseFbId,
                    "professorUid" to professorUid,
                    "alunoFirebaseId" to alunoFirebaseId,
                    "alunoAuthUid" to alunoUid,
                    "nomeModelo" to "Anamnese Padrão Inicial",
                    "profissionalResponsavel" to "",
                    "identificadorExterno" to "PADRAO_OBRIGATORIA",
                    "excluida" to false,
                    "status" to "PENDENTE",
                    "dataCriacao" to hojeStr,
                    "dataEnvio" to hojeStr,
                    "dataInicioResposta" to "",
                    "dataResposta" to "",
                    "updatedAtMillis" to agoraMs
                )
            )
            gravacoes++
        }
        perguntasPadrao.forEachIndexed { idx, (texto, tipo, opcoes) ->
            val pergId = "perg_padrao_${alunoFirebaseId}_$idx"
            if (pergId in idsPerguntasExistentes) return@forEachIndexed
            lote.set(
                colecaoPerguntas.document(pergId),
                hashMapOf<String, Any>(
                    "firestoreId" to pergId,
                    "texto" to texto,
                    "tipoResposta" to tipo,
                    "opcoes" to opcoes,
                    "obrigatoria" to (idx in obrigatoriasIdx),
                    "ordem" to idx
                )
            )
            gravacoes++
        }
        if (gravacoes > 0) {
            lote.commit().await()
        }
    }

    private suspend fun importarAnamneseRemota(
        documento: DocumentSnapshot,
        alunoId: Long,
        uidAutenticado: String,
        importarRespostas: Boolean
    ): Long {
        val firestoreId = documento.getString("firestoreId") ?: documento.id
        val nomeModelo = documento.getString("nomeModelo") ?: ""
        val statusRemoto = documento.getString("status") ?: "PENDENTE"
        val dataCriacao = documento.getString("dataCriacao") ?: ""
        val dataEnvioRemota = documento.getString("dataEnvio") ?: ""
        val dataInicioRemota = documento.getString("dataInicioResposta") ?: ""
        val dataRespostaRemota = documento.getString("dataResposta") ?: ""
        val profissionalResponsavel = documento.getString("profissionalResponsavel") ?: ""
        val identificadorExterno = documento.getString("identificadorExterno") ?: ""
        val updatedAtMillis = documento.getLong("updatedAtMillis") ?: 0L
        val excluidaRemota = documento.getBoolean("excluida") ?: false
        val perguntasRemotas = documento.reference.collection("perguntas").get().await()
        val respostasRemotasDocs = if (importarRespostas) {
            val consultaRespostas = documento.reference.collection("respostas")
            val perfilUsuario = usuarioDao.buscarPorFirebaseUid(uidAutenticado)?.perfil
            if (perfilUsuario == PERFIL_ALUNO) {
                consultaRespostas.whereEqualTo("alunoAuthUid", uidAutenticado).get()
                    .await().documents
            } else {
                consultaRespostas.get().await().documents
            }
        } else {

            emptyList<DocumentSnapshot>()
        }

        val anamneseDao = database.anamneseAtribuidaDao()
        val perguntaDao = database.perguntaAnamneseAtribuidaDao()
        val respostaDao = database.respostaAnamneseDao()
        return database.withTransaction {
            val existente = anamneseDao.buscarPorFirestoreId(firestoreId)
            val statusLocal = existente?.status
            val dataEnvioLocal = existente?.dataEnvio ?: ""
            val dataInicioLocal = existente?.dataInicioResposta ?: ""
            val dataRespostaLocal = existente?.dataResposta ?: ""
            val foiReenviadaPeloProfessor =
                existente != null &&
                        updatedAtMillis > existente.updatedAtMillis &&
                        statusRemoto == "PENDENTE"
            val statusFinal = if (foiReenviadaPeloProfessor) {
                "PENDENTE"
            } else {
                combinarStatus(statusLocal, statusRemoto)
            }
            val dataEnvioFinal = if (foiReenviadaPeloProfessor) {
                dataEnvioRemota
            } else {
                escolherDataMaisCompleta(dataEnvioLocal, dataEnvioRemota)
            }
            val dataInicioFinal = if (foiReenviadaPeloProfessor) {
                ""
            } else {
                escolherDataMaisCompleta(dataInicioLocal, dataInicioRemota)
            }
            val dataRespostaFinal = if (foiReenviadaPeloProfessor) {
                ""
            } else {
                escolherDataMaisCompleta(dataRespostaLocal, dataRespostaRemota)
            }
            val ehPadraoObrigatoria = identificadorExterno == "PADRAO_OBRIGATORIA" ||
                    nomeModelo.equals("Anamnese Padrão Inicial", ignoreCase = true)
            val excluidaFinal = if (ehPadraoObrigatoria && !excluidaRemota) {
                false
            } else {
                (existente?.excluida == true) || excluidaRemota
            }
            val anamneseLocalId = if (existente == null) {
                anamneseDao.inserirRecebidaDoFirestore(
                    AnamneseAtribuidaEntity(
                        id = 0L,
                        alunoId = alunoId,
                        modeloId = 0L,
                        nomeModelo = nomeModelo,
                        status = statusFinal,
                        dataCriacao = dataCriacao,
                        dataEnvio = dataEnvioFinal,
                        dataInicioResposta = dataInicioFinal,
                        dataResposta = dataRespostaFinal,
                        profissionalResponsavel = profissionalResponsavel,
                        identificadorExterno = identificadorExterno,
                        firestoreId = firestoreId,
                        updatedAtMillis = updatedAtMillis,
                        excluida = excluidaFinal
                    )
                )
            } else {
                anamneseDao.atualizarRecebidaDoFirestore(
                    firestoreId = firestoreId,
                    nomeModelo = nomeModelo.ifBlank { existente.nomeModelo },
                    status = statusFinal,
                    dataCriacao = dataCriacao.ifBlank { existente.dataCriacao },
                    dataEnvio = dataEnvioFinal,
                    dataInicioResposta = dataInicioFinal,
                    dataResposta = dataRespostaFinal,
                    profissionalResponsavel = profissionalResponsavel.ifBlank {
                        existente.profissionalResponsavel
                    },
                    identificadorExterno = identificadorExterno.ifBlank {
                        existente.identificadorExterno
                    },
                    updatedAtMillis = maxOf(existente.updatedAtMillis, updatedAtMillis),
                    excluida = excluidaFinal
                )
                existente.id
            }
            if (anamneseLocalId <= 0L) {
                throw IllegalStateException("Não foi possível importar a anamnese $firestoreId.")
            }
            if (foiReenviadaPeloProfessor) {
                respostaDao.excluirPorAnamnese(anamneseLocalId)
            }
            val idsPerguntasAtivas = mutableListOf<String>()
            for (perguntaDocumento in perguntasRemotas.documents) {
                val perguntaFirestoreId =
                    perguntaDocumento.getString("firestoreId") ?: perguntaDocumento.id
                idsPerguntasAtivas.add(perguntaFirestoreId)
                val pergunta = PerguntaAnamneseAtribuidaEntity(
                    id = 0L,
                    anamneseAtribuidaId = anamneseLocalId,
                    perguntaModeloId = null,
                    texto = perguntaDocumento.getString("texto") ?: "",
                    tipoResposta = perguntaDocumento.getString("tipoResposta") ?: "TEXTO",
                    opcoes = perguntaDocumento.getString("opcoes") ?: "",
                    obrigatoria = perguntaDocumento.getBoolean("obrigatoria") ?: false,
                    ordem = (perguntaDocumento.getLong("ordem") ?: 0L).toInt(),
                    firestoreId = perguntaFirestoreId
                )
                perguntaDao.inserirOuAtualizarParaSincronizacao(pergunta)
            }
            if (idsPerguntasAtivas.isNotEmpty()) {
                perguntaDao.excluirObsoletas(anamneseLocalId, idsPerguntasAtivas)
            }
            if (importarRespostas && !foiReenviadaPeloProfessor) {
                val perfilUsuario = usuarioDao.buscarPorFirebaseUid(uidAutenticado)?.perfil
                for (respostaDocumento in respostasRemotasDocs) {
                    val respostaUid = respostaDocumento.getString("alunoAuthUid")
                    if (!respostaUid.isNullOrBlank() && respostaUid != uidAutenticado && perfilUsuario == PERFIL_ALUNO) {
                        continue
                    }
                    val perguntaFirestoreId =
                        respostaDocumento.getString("perguntaFirestoreId") ?: respostaDocumento.id
                    val respostaRemota = respostaDocumento.getString("resposta") ?: ""
                    val dataAtualizacaoRemota = respostaDocumento.getString("dataAtualizacao") ?: ""
                    val respostaExistente =
                        respostaDao.buscarPorPerguntaFirestoreId(perguntaFirestoreId)
                    if (respostaExistente != null && respostaExistente.resposta.isNotBlank() && respostaRemota.isBlank()) {
                        continue
                    }
                    respostaDao.salvarRespostaSincronizada(
                        perguntaFirestoreId = perguntaFirestoreId,
                        resposta = respostaRemota,
                        dataAtualizacao = dataAtualizacaoRemota
                    )
                }
            }
            anamneseLocalId
        }
    }

    private suspend fun enviarRespostasLocaisDoAluno(
        documento: DocumentSnapshot,
        anamneseFirestoreId: String,
        anamneseLocalId: Long,
        anamneseLocal: AnamneseAtribuidaEntity,
        alunoId: Long,
        uid: String
    ) {
        val respostaDao = database.respostaAnamneseDao()
        val perguntaDao = database.perguntaAnamneseAtribuidaDao()
        val respostasLocais = respostaDao.buscarTodasPorAnamneseDoAluno(anamneseLocalId, alunoId)
        val perguntasLocais = perguntaDao.listarParaSincronizacao(anamneseLocalId)
        val alunoFirebaseId = documento.getString("alunoFirebaseId")
            ?: database.alunoDao().buscarPorIdDireto(alunoId)?.firebaseId
            ?: throw IllegalStateException("Atribuição sem alunoFirebaseId.")
        val documentoAnamnese = firestore
            .collection(COLECAO_ALUNOS)
            .document(alunoFirebaseId)
            .collection("anamneses_atribuidas")
            .document(anamneseFirestoreId)
        if (!documento.exists()) {
            val docAluno =
                firestore.collection(COLECAO_ALUNOS).document(alunoFirebaseId).get().await()
            val profUid = docAluno.getString("professorUid") ?: return
            documentoAnamnese.set(
                hashMapOf<String, Any>(
                    "firestoreId" to anamneseFirestoreId,
                    "professorUid" to profUid,
                    "alunoFirebaseId" to alunoFirebaseId,
                    "alunoAuthUid" to uid,
                    "nomeModelo" to anamneseLocal.nomeModelo.ifBlank { "Anamnese Padrão Inicial" },
                    "profissionalResponsavel" to anamneseLocal.profissionalResponsavel,
                    "identificadorExterno" to "PADRAO_OBRIGATORIA",
                    "excluida" to false,
                    "status" to anamneseLocal.status,
                    "dataCriacao" to anamneseLocal.dataCriacao,
                    "dataEnvio" to anamneseLocal.dataEnvio,
                    "dataInicioResposta" to anamneseLocal.dataInicioResposta,
                    "dataResposta" to anamneseLocal.dataResposta,
                    "updatedAtMillis" to maxOf(
                        anamneseLocal.updatedAtMillis,
                        System.currentTimeMillis()
                    )
                ),
                SetOptions.merge()
            ).await()
        }
        val anamneseJaExisteNoServidor = documento.exists()
        val firestoreIdPorPerguntaLocal = mutableMapOf<Long, String>()
        for (pergunta in perguntasLocais) {
            val idExistente = pergunta.firestoreId?.takeIf { it.isNotBlank() }
            if (anamneseJaExisteNoServidor) {
                if (idExistente != null) {
                    firestoreIdPorPerguntaLocal[pergunta.id] = idExistente
                }
                continue
            }
            val pFbId = idExistente ?: UUID.randomUUID().toString().also {
                perguntaDao.atribuirFirestoreId(pergunta.id, it)
            }
            firestoreIdPorPerguntaLocal[pergunta.id] = pFbId
            documentoAnamnese.collection("perguntas").document(pFbId).set(
                hashMapOf(
                    "firestoreId" to pFbId,
                    "texto" to pergunta.texto,
                    "tipoResposta" to pergunta.tipoResposta,
                    "opcoes" to pergunta.opcoes,
                    "obrigatoria" to pergunta.obrigatoria,
                    "ordem" to pergunta.ordem
                ),
                SetOptions.merge()
            ).await()
        }
        for (respostaLocal in respostasLocais) {
            if (respostaLocal.resposta.isBlank()) continue
            val perguntaFirestoreId =
                firestoreIdPorPerguntaLocal[respostaLocal.perguntaAtribuidaId] ?: continue
            val dadosResposta = hashMapOf(
                "perguntaFirestoreId" to perguntaFirestoreId,
                "alunoAuthUid" to uid,
                "resposta" to respostaLocal.resposta,
                "dataAtualizacao" to respostaLocal.dataAtualizacao
            )
            documentoAnamnese
                .collection("respostas")
                .document(perguntaFirestoreId)
                .set(dadosResposta, SetOptions.merge())
                .await()
        }
        val statusRemoto = documento.getString("status") ?: "PENDENTE"
        val statusFinal = combinarStatus(anamneseLocal.status, statusRemoto)
        val remotoMillis = documento.getLong("updatedAtMillis") ?: 0L
        val uidRemoto = documento.getString("alunoAuthUid")
        if (!documento.exists() || anamneseLocal.updatedAtMillis > remotoMillis || statusFinal != statusRemoto || uidRemoto != uid) {
            val atualizacaoStatus = hashMapOf<String, Any>(
                "alunoAuthUid" to uid,
                "status" to statusFinal,
                "dataInicioResposta" to escolherDataMaisCompleta(
                    anamneseLocal.dataInicioResposta,
                    documento.getString("dataInicioResposta") ?: ""
                ),
                "dataResposta" to escolherDataMaisCompleta(
                    anamneseLocal.dataResposta,
                    documento.getString("dataResposta") ?: ""
                ),
                "updatedAtMillis" to maxOf(
                    anamneseLocal.updatedAtMillis,
                    remotoMillis,
                    System.currentTimeMillis()
                )
            )
            documentoAnamnese.set(atualizacaoStatus, SetOptions.merge()).await()
        }
    }

    private fun combinarStatus(
        statusLocal: String?,
        statusRemoto: String
    ): String {
        if (statusLocal.isNullOrBlank()) return statusRemoto
        fun prioridade(status: String): Int {
            return when (status.uppercase()) {
                "CONCLUIDA", "CONCLUÍDA", "FINALIZADA", "RESPONDIDA" -> 3
                "EM_ANDAMENTO", "EM ANDAMENTO" -> 2
                "PENDENTE", "ENVIADA" -> 1
                "NAO_ENVIADA", "NÃO_ENVIADA" -> 0
                else -> 0
            }
        }
        return if (prioridade(statusLocal) > prioridade(statusRemoto)) statusLocal else statusRemoto
    }

    private fun escolherDataMaisCompleta(
        local: String,
        remota: String
    ): String {
        return when {
            local.isBlank() -> remota
            remota.isBlank() -> local
            else -> local
        }
    }

    private suspend fun importarModeloRemoto(
        documento: DocumentSnapshot,
        usuarioLocalId: Long,
        modeloDao: ModeloAnamneseDao,
        perguntaDao: PerguntaModeloAnamneseDao
    ) {
        val categoria = documento.getString("categoria")
            ?: throw IllegalStateException("Modelo remoto sem categoria: ${documento.id}")
        require(categoria == "PADRAO" || categoria == "PERSONALIZADO") {
            "Categoria inválida no modelo remoto: $categoria"
        }
        val firestoreId = documento.getString("firestoreId") ?: documento.id
        val nome = documento.getString("nome") ?: ""
        val descricao = documento.getString("descricao") ?: ""
        val ativo = documento.getBoolean("ativo") ?: true
        val dataCriacao = documento.getString("dataCriacao") ?: ""
        val dataAtualizacao = documento.getString("dataAtualizacao") ?: ""
        val updatedAtMillis = documento.getLong("updatedAtMillis") ?: 0L
        val excluido = documento.getBoolean("deleted") ?: false
        val deletedAtMillis = documento.getLong("deletedAtMillis")
        val perguntasBruto = documento.get("perguntas")
        val perguntasRemotas =
            if (perguntasBruto is List<Any?>) perguntasBruto else emptyList<Any?>()
        val perguntasConvertidas = perguntasRemotas.mapNotNull { item ->
            val mapa = item as? Map<String, Any?> ?: return@mapNotNull null
            PerguntaModeloAnamneseEntity(
                id = 0L,
                modeloId = 0L,
                texto = mapa["texto"] as? String ?: "",
                tipoResposta = mapa["tipoResposta"] as? String ?: "TEXTO",
                opcoes = mapa["opcoes"] as? String ?: "",
                obrigatoria = mapa["obrigatoria"] as? Boolean ?: false,
                ordem = (mapa["ordem"] as? Number)?.toInt() ?: 0
            )
        }
        database.withTransaction {
            val existente = modeloDao.buscarPorFirestoreId(firestoreId)
            val modeloLocal = if (existente == null) {
                val novo = ModeloAnamneseEntity(
                    id = 0L,
                    nome = nome,
                    descricao = descricao,
                    categoria = categoria,
                    ativo = ativo && !excluido,
                    dataCriacao = dataCriacao,
                    dataAtualizacao = dataAtualizacao,
                    professorId = usuarioLocalId,
                    firestoreId = firestoreId,
                    excluido = excluido,
                    updatedAtMillis = updatedAtMillis,
                    deletedAtMillis = deletedAtMillis
                )
                val novoId = modeloDao.inserir(novo)
                novo.copy(id = novoId)
            } else {
                val atualizado = existente.copy(
                    nome = nome,
                    descricao = descricao,
                    ativo = ativo && !excluido,
                    dataCriacao = dataCriacao,
                    dataAtualizacao = dataAtualizacao,
                    excluido = excluido,
                    updatedAtMillis = updatedAtMillis,
                    deletedAtMillis = deletedAtMillis
                )
                modeloDao.atualizar(atualizado)
                atualizado
            }
            perguntaDao.excluirTodasDoModelo(modeloLocal.id)
            if (!excluido && perguntasConvertidas.isNotEmpty()) {
                perguntaDao.inserirTodas(
                    perguntasConvertidas.map {
                        it.copy(id = 0L, modeloId = modeloLocal.id)
                    }
                )
            }
        }
    }

    private suspend fun vincularContaAlunoNoFirestore(
        alunoFirebaseId: String,
        uid: String,
        emailAutenticado: String
    ): String {
        val documento = firestore
            .collection(COLECAO_ALUNOS)
            .document(alunoFirebaseId)
        return firestore.runTransaction { transacao ->
            val snapshot = transacao.get(documento)
            if (!snapshot.exists()) {
                throw IllegalStateException("Cadastro remoto do aluno não encontrado.")
            }
            val emailCadastro = snapshot.getString("email")
                ?.trim()
                ?.lowercase()
                ?: throw IllegalStateException("Cadastro remoto sem e-mail.")
            if (emailCadastro != emailAutenticado.trim().lowercase()) {
                throw SecurityException("O e-mail da conta autenticada não corresponde ao cadastro do aluno.")
            }
            val uidExistente = snapshot.getString("alunoAuthUid")
            if (!uidExistente.isNullOrBlank() && uidExistente != uid) {
                throw SecurityException("Este cadastro já está vinculado a outra conta Firebase.")
            }
            if (uidExistente.isNullOrBlank()) {
                transacao.update(documento, "alunoAuthUid", uid)
            }
            snapshot.getString("professorUid")
                ?: throw IllegalStateException("Cadastro remoto sem professorUid.")
        }.await()
    }

    fun iniciarMonitoramentoTempoRealAluno(
        scope: CoroutineScope,
        alunoFirebaseId: String
    ): ListenerRegistration? {
        if (alunoFirebaseId.isBlank()) return null
        var jobAnamneses: Job? = null
        var jobTreinos: Job? = null
        val regAnamneses = firestore.collection(COLECAO_ALUNOS)
            .document(alunoFirebaseId)
            .collection("anamneses_atribuidas")
            .addSnapshotListener { snapshots, err ->
                if (err != null || snapshots == null || snapshots.metadata.hasPendingWrites()) return@addSnapshotListener
                jobAnamneses?.cancel()
                jobAnamneses = scope.launch(Dispatchers.IO) {
                    delay(800L)
                    sincronizarAnamnesesAtribuidasDoAluno()
                }
            }
        val regTreinos = firestore.collection(COLECAO_ALUNOS)
            .document(alunoFirebaseId)
            .collection("treinos")
            .addSnapshotListener { snapshots, err ->
                if (err != null || snapshots == null || snapshots.metadata.hasPendingWrites()) return@addSnapshotListener
                jobTreinos?.cancel()
                jobTreinos = scope.launch(Dispatchers.IO) {
                    delay(800L)
                    sincronizarTreinosDoAluno()
                }
            }
        return ListenerRegistration {
            regAnamneses.remove()
            regTreinos.remove()
            jobAnamneses?.cancel()
            jobTreinos?.cancel()
        }
    }
}