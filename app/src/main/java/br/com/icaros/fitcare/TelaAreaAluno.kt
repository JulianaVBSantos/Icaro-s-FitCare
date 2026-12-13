package br.com.icaros.fitcare

import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Timer
import androidx.compose.foundation.Image
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import androidx.compose.foundation.horizontalScroll
import kotlinx.coroutines.tasks.await
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.icaros.fitcare.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import androidx.compose.runtime.saveable.rememberSaveable

private fun ehOpcaoOutro(opcao: String): Boolean {
    val norm = opcao.trim().lowercase(Locale.ROOT)
    return norm == "outro" || norm == "outros" || norm == "outra" || norm == "outras"
}

private fun extrairItensResposta(
    tipoResposta: String,
    respostaBruta: String
): List<String> {
    if (respostaBruta.isBlank()) return emptyList()
    if (respostaBruta.trim().startsWith("[")) {
        return try {
            val json = JSONArray(respostaBruta)
            (0 until json.length()).mapNotNull { i ->
                json.optString(i).trim().takeIf { it.isNotBlank() }
            }
        } catch (e: Exception) {
            emptyList<String>()
        }
    }
    return listOf(respostaBruta.trim())
}

private fun respostaEstaPreenchida(
    tipoResposta: String,
    resposta: String?
): Boolean {
    if (resposta.isNullOrBlank()) return false
    if (resposta == "SIM_ABERTO") return false
    if (resposta.equals("Sim:", ignoreCase = true)) return false
    val itens = extrairItensResposta(tipoResposta, resposta)
    if (itens.isEmpty()) return false
    if (itens.any { ehOpcaoOutro(it) }) return false
    if (itens.any { it.equals("Outro:", ignoreCase = true) }) return false
    return true
}


private const val DESCANSO_PADRAO_SEGUNDOS = 30

/** Segundos do descanso prescrito, ou null se estiver em branco, inválido ou 00:00. */
private fun parsearSegundosDescansoOuNull(texto: String): Int? {
    val limpo = texto.trim()
    if (limpo.isBlank()) return null
    val mmss = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(limpo)
    val total = if (mmss != null) {
        (mmss.groupValues[1].toIntOrNull() ?: 0) * 60 + (mmss.groupValues[2].toIntOrNull() ?: 0)
    } else {
        limpo.filter { it.isDigit() }.toIntOrNull() ?: 0
    }
    return total.takeIf { it > 0 }
}

/** Descanso para o timer: o prescrito pelo professor ou, se não houver, 00:30. */
private fun parsearSegundosDescanso(texto: String): Int =
    parsearSegundosDescansoOuNull(texto) ?: DESCANSO_PADRAO_SEGUNDOS

/** Descanso prescrito nas observações do exercício (null se o professor não definiu). */
private fun descansoPrescritoSegundos(observacoes: String): Int? {
    val txt = SubstituicaoExercicio.descansoDe(observacoes).ifBlank {
        observacoes.trim().takeIf { Regex("^\\d{1,2}:\\d{2}$").matches(it) }.orEmpty()
    }
    return parsearSegundosDescansoOuNull(txt)
}

private fun parsearNumeroSeries(texto: String): Int {
    val n = texto.filter { it.isDigit() }.toIntOrNull()
    return (n ?: 3).coerceIn(1, 20)
}

private fun formatarRespostaAluno(
    tipoResposta: String,
    respostaBruta: String
): String {
    if (respostaBruta == "SIM_ABERTO") return "Sim"
    val itens = extrairItensResposta(tipoResposta, respostaBruta)
    return if (itens.isEmpty()) "" else itens.joinToString(", ")
}

private suspend fun sincronizarAcompanhamentoAlunoComRespostas(
    alunoId: Long,
    alunoRepository: AlunoRepository,
    perguntas: List<PerguntaAnamneseAtribuidaEntity>,
    respostas: Map<Long, String>
) {
    val aluno = alunoRepository.buscarPorIdDireto(alunoId) ?: return
    val condicoesExtraidas = linkedSetOf<String>()
    val restricoesExtraidas = linkedSetOf<String>()
    var atualizouCondicoes = false
    var atualizouRestricoes = false

    for (pergunta in perguntas) {
        if (pergunta.tipoResposta == "SIM_NAO") continue
        val tituloLower = pergunta.texto.lowercase(Locale.ROOT)
        val respostaBruta = respostas[pergunta.id].orEmpty().trim()
        if (respostaBruta.isBlank()) continue

        val itens = extrairItensResposta(pergunta.tipoResposta, respostaBruta)
            .map { item ->
                when {
                    item.startsWith("Outro:", ignoreCase = true) -> item.substringAfter(":").trim()
                    item.startsWith("Detalhes:", ignoreCase = true) -> item.substringAfter(":")
                        .trim()

                    else -> item
                }
            }
            .filter {
                it.isNotBlank() &&
                        !it.equals("Nenhuma", ignoreCase = true) &&
                        !it.equals("Não", ignoreCase = true) &&
                        !it.equals("Nao", ignoreCase = true) &&
                        !it.equals("Sim", ignoreCase = true) &&
                        !it.equals("SIM_ABERTO", ignoreCase = true) &&
                        !ehOpcaoOutro(it)
            }

        when {
            tituloLower.contains("condiç") ||
                    tituloLower.contains("condic") ||
                    tituloLower.contains("saúde") ||
                    tituloLower.contains("saude") ||
                    tituloLower.contains("dor") -> {
                atualizouCondicoes = true
                if (!respostaBruta.equals("Não", ignoreCase = true)) {
                    condicoesExtraidas.addAll(itens)
                }
            }

            tituloLower.contains("restriç") ||
                    tituloLower.contains("restric") ||
                    tituloLower.contains("limitaç") ||
                    tituloLower.contains("limitac") -> {
                atualizouRestricoes = true
                if (!respostaBruta.equals("Não", ignoreCase = true)) {
                    restricoesExtraidas.addAll(itens)
                }
            }
        }
    }

    val novasCondicoes =
        if (atualizouCondicoes) condicoesExtraidas.joinToString(", ") else aluno.condicoes
    val novasRestricoes =
        if (atualizouRestricoes) restricoesExtraidas.joinToString(", ") else aluno.restricoes
    val totalItens = novasCondicoes.split(",").count { it.trim().isNotBlank() } +
            novasRestricoes.split(",").count { it.trim().isNotBlank() }

    val novoStatus = when {
        totalItens == 0 -> "Normal"
        totalItens == 1 -> "Atenção"
        else -> "Prioridade"
    }
    var novoObjetivo = aluno.objetivo
    for (pergunta in perguntas) {
        val tituloLower = pergunta.texto.lowercase(Locale.ROOT)
        val respostaBruta = respostas[pergunta.id].orEmpty().trim()
        if (respostaBruta.isBlank()) continue
        if (tituloLower.contains("objetivo")) {
            val objExtraido = formatarRespostaAluno(pergunta.tipoResposta, respostaBruta)
                .removePrefix("Outro:")
                .trim()
            if (objExtraido.isNotBlank()) {
                novoObjetivo = objExtraido
            }
        }
    }

    val alunoAtualizado = aluno.copy(
        objetivo = novoObjetivo,
        condicoes = novasCondicoes,
        restricoes = novasRestricoes,
        status = novoStatus
    )
    alunoRepository.atualizarDireto(alunoAtualizado)

    if (!aluno.firebaseId.isNullOrBlank()) {
        try {
            com.google.firebase.firestore.FirebaseFirestore.getInstance()
                .collection("alunos")
                .document(aluno.firebaseId)
                .set(
                    mapOf(
                        "objetivo" to novoObjetivo,
                        "condicoes" to novasCondicoes,
                        "restricoes" to novasRestricoes
                    ),
                    com.google.firebase.firestore.SetOptions.merge()
                )
                .await()
        } catch (_: Exception) {
        }
    }

}

@Composable
fun TelaAreaAluno(
    alunoId: Long?,
    anamneseRepository: AnamneseAtribuidaRepository,
    respostaRepository: RespostaAnamneseRepository,
    documentoRepository: AnamneseRepository,
    alunoRepository: AlunoRepository,
    onSair: () -> Unit,
    usuarioRepository: UsuarioRepository,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val prefsSessao = remember {
        context.getSharedPreferences("fitcare_sessao", android.content.Context.MODE_PRIVATE)
    }
    val temaEscuro =
        temaEscuroAtivoState || prefsSessao.getBoolean("tema_escuro_ativo", isSystemInDarkTheme())

    val corFundo = if (temaEscuro) Color(0xFF0F1722) else Color(0xFFEAF3F9)
    val corCabecalhoTopo = if (temaEscuro) Color(0xFF141F2E) else Color(0xFFDCEEFF)
    val corCabecalhoBase = if (temaEscuro) Color(0xFF0F1722) else Color(0xFFEAF3F9)
    val corCartao = if (temaEscuro) Color(0xFF172331) else Color.White
    val corCardSecundario = if (temaEscuro) Color(0xFF1E2D3D) else Color(0xFFF0F6FC)
    val corTextoPrincipal = if (temaEscuro) Color(0xFFEAF2FA) else Color(0xFF002B5C)
    val corTextoSecundario = if (temaEscuro) Color(0xFFA2B5C8) else Color(0xFF526579)
    val corDestaque = if (temaEscuro) Color(0xFF7AB8F5) else Color(0xFF002B5C)

    val db = remember { FitCareDatabase.getDatabase(context) }
    val treinoDao = remember { db.treinoDao() }
    val periodizacaoDao = remember { db.periodizacaoDao() }

    val emailSalvoAluno = remember {
        SessaoUsuario.usuarioAtual?.email
            ?: FirebaseAuth.getInstance().currentUser?.email
            ?: prefsSessao.getString("email_aluno_logado", "").orEmpty()
    }
    var idAlunoResolvido by rememberSaveable {
        mutableStateOf(
            (alunoId ?: SessaoUsuario.usuarioAtual?.alunoId
            ?: prefsSessao.getLong("aluno_id_resolvido", 0L))
                .takeIf { it > 0L }
        )
    }
    var resolvendoCadastroAluno by remember { mutableStateOf(idAlunoResolvido == null) }
    val idAluno = idAlunoResolvido

    LaunchedEffect(alunoId, emailSalvoAluno) {
        resolvendoCadastroAluno = true
        withContext(Dispatchers.IO) {
            try {
                val candidato = alunoId
                    ?: SessaoUsuario.usuarioAtual?.alunoId
                    ?: prefsSessao.getLong("aluno_id_resolvido", 0L).takeIf { it > 0L }
                if (candidato != null && candidato > 0L) {
                    idAlunoResolvido = candidato
                    prefsSessao.edit().putLong("aluno_id_resolvido", candidato).apply()
                    if (emailSalvoAluno.isNotBlank()) {
                        prefsSessao.edit().putString("email_aluno_logado", emailSalvoAluno).apply()
                    }
                } else if (emailSalvoAluno.isNotBlank()) {
                    val ent =
                        db.alunoDao().buscarPorEmail(emailSalvoAluno.trim().lowercase(Locale.ROOT))
                    if (ent != null) {
                        idAlunoResolvido = ent.id
                        prefsSessao.edit()
                            .putLong("aluno_id_resolvido", ent.id)
                            .putString("email_aluno_logado", emailSalvoAluno)
                            .apply()
                    }
                }
            } finally {
                resolvendoCadastroAluno = false
            }
        }
    }

    LaunchedEffect(idAluno) {
        if (idAluno != null && idAluno > 0L) {
            withContext(Dispatchers.IO) {
                try {
                    val syncService = FirestoreSyncService(db.usuarioDao(), db)
                    syncService.sincronizarAnamnesesAtribuidasDoAluno()
                    syncService.sincronizarTreinosDoAluno()
                } catch (_: Exception) {
                }
            }
        }
    }

    // Fazer novas anamneses atribuídas aparecerem instantaneamente para o aluno
    DisposableEffect(idAluno) {
        var listener: com.google.firebase.firestore.ListenerRegistration? = null
        if (idAluno != null && idAluno > 0L) {
            scope.launch(Dispatchers.IO) {
                val alunoEnt = db.alunoDao().buscarPorIdDireto(idAluno)
                val fbId = alunoEnt?.firebaseId
                if (!fbId.isNullOrBlank()) {
                    val syncService = FirestoreSyncService(db.usuarioDao(), db)
                    withContext(Dispatchers.Main) {
                        listener = syncService.iniciarMonitoramentoTempoRealAluno(scope, fbId)
                    }
                }
            }
        }
        onDispose {
            listener?.remove()
        }
    }

    // Histórico de cargas: envia ao professor o que ficou só neste aparelho
    LaunchedEffect(idAluno) {
        val idLocal = idAluno ?: return@LaunchedEffect
        if (idLocal <= 0L) return@LaunchedEffect
        val fbId = withContext(Dispatchers.IO) {
            runCatching { db.alunoDao().buscarPorIdDireto(idLocal)?.firebaseId }.getOrNull()
        }
        HistoricoCargasAlunoStorage.sincronizarDoFirestore(context, idLocal, fbId)
    }

    // A Activity pode restaurar a tela antes de a sessão em memória estar pronta.
    // A chave da sessão força a recriação do Flow quando o usuário for restaurado,
    // sem consultar o repositório com uma sessão nula ou de outro perfil.
    val chaveSessaoAnamnese = SessaoUsuario.usuarioAtual?.let { usuario ->
        "${usuario.id}:${usuario.perfil}:${usuario.alunoId}"
    }.orEmpty()

    val anamnesesFlow = remember(idAluno, chaveSessaoAnamnese) {
        val sessaoAlunoValida = SessaoUsuario.ehAluno() &&
                SessaoUsuario.usuarioAtual?.alunoId == idAluno

        if (idAluno != null && idAluno > 0L && sessaoAlunoValida) {
            anamneseRepository.listarPorAluno(idAluno)
        } else {
            flowOf(emptyList())
        }
    }
    val anamneses by anamnesesFlow.collectAsState(initial = emptyList())

    val treinosFlow = remember(idAluno) {
        if (idAluno != null && idAluno > 0L) treinoDao.listarTreinosDoAluno(idAluno)
        else flowOf(emptyList())
    }
    val treinosAluno by treinosFlow.collectAsState(initial = emptyList())

    val macrociclosFlow = remember(idAluno) {
        flowOf(emptyList<MacrocicloEntity>())
    }
    val macrociclosAluno by macrociclosFlow.collectAsState(initial = emptyList())

    var dadosPeriodizacaoRemota by remember(idAluno) { mutableStateOf<Map<String, Any>?>(null) }
    var infoProfessor by remember(idAluno) {
        mutableStateOf<Pair<String, String?>>(
            prefsSessao.getString("info_prof_nome_$idAluno", "").orEmpty() to
                    prefsSessao.getString("info_prof_foto_$idAluno", null)
        )
    }
    LaunchedEffect(idAluno, emailSalvoAluno) {
        if (idAluno != null && idAluno > 0L) {
            // Aluno novo: os dados do personal podem ainda não ter chegado ao Firestore.
            // Tenta algumas vezes (3s, 6s, 9s) antes de desistir.
            var tentativaInfoProf = 0
            while (tentativaInfoProf < 4) {
                withContext(Dispatchers.IO) {
                    try {
                        val dbFs = FirebaseFirestore.getInstance()
                        val uidAluno = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
                        val alunoEnt = db.alunoDao().buscarPorIdDireto(idAluno)
                        var fbId = alunoEnt?.firebaseId.orEmpty()

                        // 1. Se ainda não tem firebaseId no Room, busca no doc usuarios/{uidAluno}
                        var profUid = ""
                        if (uidAluno.isNotBlank()) {
                            val userAlunoSnap = runCatching {
                                dbFs.collection("usuarios").document(uidAluno).get().await()
                            }.getOrNull()
                            if (userAlunoSnap != null && userAlunoSnap.exists()) {
                                if (fbId.isBlank()) {
                                    fbId = userAlunoSnap.getString("alunoFirebaseId")
                                        ?: userAlunoSnap.getString("firebaseId")
                                                ?: ""
                                }
                                profUid = userAlunoSnap.getString("professorUid").orEmpty()
                            }
                        }

                        // 2. Busca o documento do aluno em "alunos/{fbId}"
                        var alunoDocSnap = if (fbId.isNotBlank()) {
                            runCatching {
                                dbFs.collection("alunos").document(fbId).get().await()
                            }.getOrNull()
                        } else null

                        // 3. Fallback por e-mail em "alunos"
                        if ((alunoDocSnap == null || !alunoDocSnap.exists()) && emailSalvoAluno.isNotBlank()) {
                            val querySnap = runCatching {
                                dbFs.collection("alunos")
                                    .whereEqualTo(
                                        "email",
                                        emailSalvoAluno.trim().lowercase(Locale.ROOT)
                                    )
                                    .limit(1)
                                    .get()
                                    .await()
                            }.getOrNull()
                            alunoDocSnap = querySnap?.documents?.firstOrNull()
                            if (alunoDocSnap != null && alunoDocSnap.exists()) {
                                fbId = alunoDocSnap.id
                            }
                        }

                        if (fbId.isNotBlank()) {
                            val docPer = runCatching {
                                dbFs.collection("alunos")
                                    .document(fbId)
                                    .collection("periodizacao")
                                    .document("atual")
                                    .get()
                                    .await()
                            }.getOrNull()
                            if (docPer != null && docPer.exists()) {
                                dadosPeriodizacaoRemota = docPer.data
                            }
                        }

                        // 3b. Aluno recém-criado: localiza o cadastro pelo UID de autenticação
                        if ((alunoDocSnap == null || !alunoDocSnap.exists()) && uidAluno.isNotBlank()) {
                            val porUid = runCatching {
                                dbFs.collection("alunos")
                                    .whereEqualTo("alunoAuthUid", uidAluno)
                                    .limit(1)
                                    .get()
                                    .await()
                            }.getOrNull()?.documents?.firstOrNull()
                            if (porUid != null && porUid.exists()) alunoDocSnap = porUid
                        }

                        var nomeProf = alunoDocSnap?.getString("nomeProfessor").orEmpty()
                        var fotoProf = alunoDocSnap?.getString("fotoProfessorBase64")
                        if (profUid.isBlank()) {
                            profUid = alunoDocSnap?.getString("professorUid").orEmpty()
                        }

                        // 4. Fallback direto na coleção "usuarios/{profUid}" do professor
                        if ((nomeProf.isBlank() || fotoProf.isNullOrBlank()) && profUid.isNotBlank()) {
                            val profSnap = runCatching {
                                dbFs.collection("usuarios")
                                    .document(profUid)
                                    .get()
                                    .await()
                            }.getOrNull()
                            if (profSnap != null && profSnap.exists()) {
                                if (nomeProf.isBlank()) nomeProf =
                                    profSnap.getString("nome").orEmpty()
                                if (fotoProf.isNullOrBlank()) fotoProf =
                                    profSnap.getString("fotoPerfilBase64")
                            }
                        }

                        // Há personal vinculado mas sem nome legível: mostra o cartão mesmo assim.
                        if (nomeProf.isBlank() && profUid.isNotBlank()) nomeProf =
                            "Personal Trainer"
                        if (nomeProf.isNotBlank() || !fotoProf.isNullOrBlank()) {
                            infoProfessor = nomeProf to fotoProf
                            prefsSessao.edit()
                                .putString("info_prof_nome_$idAluno", nomeProf)
                                .putString("info_prof_foto_$idAluno", fotoProf)
                                .apply()
                        }
                    } catch (_: Exception) {
                    }
                }
                val infoCompleta = infoProfessor.first.isNotBlank() &&
                        infoProfessor.first != "Personal Trainer" &&
                        !infoProfessor.second.isNullOrBlank()
                if (infoCompleta) break
                tentativaInfoProf++
                kotlinx.coroutines.delay(3000L * tentativaInfoProf)
            }
        }
    }

    val documentosFlow = remember(idAluno, documentoRepository) {
        if (idAluno != null && idAluno > 0L) documentoRepository.listarDocumentos(idAluno)
        else flowOf(emptyList())
    }
    val documentos by documentosFlow.collectAsState(initial = emptyList())

    // ============================================================
    // LOTE 1 — Persistência robusta da sessão de treino do aluno
    // Sobrevive a process death e troca de aplicativo
    // ============================================================

    // Salva a aba atual também em SharedPreferences para restaurar
    // mesmo após o processo ser morto pelo sistema.
    var abaAtualAluno by rememberSaveable(idAluno) { mutableStateOf("DASHBOARD") }
    var anamneseSelecionadaId by remember(idAluno) { mutableStateOf<Long?>(null) }

    // Prefs dedicadas à execução do treino (por aluno)
    val prefsExecucaoAluno = remember(idAluno) {
        context.getSharedPreferences(
            "fitcare_execucao_aluno_${idAluno ?: 0L}",
            android.content.Context.MODE_PRIVATE
        )
    }

    // Prefs do timer de início do treino
    val prefsTreinoAtivo = remember(idAluno) {
        context.getSharedPreferences(
            "fitcare_treino_ativo_${idAluno ?: 0L}",
            android.content.Context.MODE_PRIVATE
        )
    }

    // Estado da ficha selecionada
    var treinoSelecionadoAlunoId by rememberSaveable(idAluno) {
        mutableStateOf(
            prefsExecucaoAluno.getLong("treino_selecionado", -1L)
                .takeIf { it > 0L }
        )
    }
    val treinoSelecionadoAluno = treinosAluno.firstOrNull { it.id == treinoSelecionadoAlunoId }

    // Flag de treino em execução
    var treinoEmExecucao by rememberSaveable(idAluno) {
        mutableStateOf(prefsExecucaoAluno.getBoolean("em_execucao", false))
    }

    // Mapa de exercícios concluídos da sessão atual
    val exerciciosConcluidosSessao = remember(idAluno) {
        mutableStateMapOf<Long, Boolean>()
    }

    // ----------------------------------------------------------
    // Restauração completa ao entrar / voltar ao app
    // ----------------------------------------------------------
    LaunchedEffect(idAluno) {
        if (idAluno == null || idAluno <= 0L) return@LaunchedEffect

        // 1. Restaura a ficha selecionada
        val treinoSalvo = prefsExecucaoAluno.getLong("treino_selecionado", -1L)
            .takeIf { it > 0L }
        if (treinoSalvo != null) {
            treinoSelecionadoAlunoId = treinoSalvo
        }

        // 2. Restaura se estava em execução
        val emExecucaoSalvo = prefsExecucaoAluno.getBoolean("em_execucao", false)
        treinoEmExecucao = emExecucaoSalvo

        // 3. Restaura os exercícios concluídos
        exerciciosConcluidosSessao.clear()
        if (treinoSalvo != null) {
            val idsSalvos = prefsExecucaoAluno
                .getStringSet("concluidos_$treinoSalvo", emptySet())
                .orEmpty()
            idsSalvos.forEach { idStr ->
                idStr.toLongOrNull()?.let { exerciciosConcluidosSessao[it] = true }
            }
        }

        // 4. Restaura a aba (evita voltar para o Dashboard)
        val abaSalva = prefsExecucaoAluno.getString("aba_atual", null)
        if (!abaSalva.isNullOrBlank()) {
            abaAtualAluno = abaSalva
        }

        // 5. Se havia treino em execução, força a tela correta
        if (emExecucaoSalvo && treinoSalvo != null) {
            abaAtualAluno = "TREINOS"
            treinoSelecionadoAlunoId = treinoSalvo
        }
    }

    // Salva a aba sempre que mudar
    LaunchedEffect(abaAtualAluno, idAluno) {
        if (idAluno != null && idAluno > 0L) {
            prefsExecucaoAluno.edit()
                .putString("aba_atual", abaAtualAluno)
                .apply()
        }
    }

    // Salva a ficha selecionada e o estado de execução
    LaunchedEffect(treinoSelecionadoAlunoId, treinoEmExecucao, idAluno) {
        if (idAluno == null || idAluno <= 0L) return@LaunchedEffect

        val editor = prefsExecucaoAluno.edit()
        if (treinoSelecionadoAlunoId != null) {
            editor.putLong("treino_selecionado", treinoSelecionadoAlunoId!!)
        } else {
            editor.remove("treino_selecionado")
        }
        editor.putBoolean("em_execucao", treinoEmExecucao)
        editor.apply()
    }

    val exerciciosSubstituidosAtivos = remember { mutableStateMapOf<Long, Boolean>() }
    var exercicioEditandoCarga by remember(idAluno) { mutableStateOf<ExercicioEntity?>(null) }
    // true quando o diálogo de carga é do 2º exercício (conjugado) de um bi-set / super-set
    var editandoSecundarioCarga by remember(idAluno) { mutableStateOf(false) }
    // true quando o diálogo de carga é do 3º exercício do tri-set
    var editandoTerciarioCarga by remember(idAluno) { mutableStateOf(false) }
    var perguntas by remember { mutableStateOf<List<PerguntaAnamneseAtribuidaEntity>>(emptyList()) }
    var respostas by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var carregando by remember { mutableStateOf(false) }
    var mensagemErro by remember { mutableStateOf("") }
    var mensagemSucesso by remember { mutableStateOf("") }
    var mensagemDocumento by remember { mutableStateOf("") }
    val salvamentosPendentes = remember { mutableMapOf<Long, Job>() }
    val anamneseSelecionada = anamneses.firstOrNull { it.id == anamneseSelecionadaId }
    val pendentes = anamneses
        .filter { it.status == "PENDENTE" || it.status == "EM_ANDAMENTO" }
        .distinctBy { anam ->
            if (anam.identificadorExterno == "PADRAO_OBRIGATORIA") "PADRAO_OBRIGATORIA"
            else anam.id.toString()
        }
    val bloqueadoPorAnamneseObrigatoria = pendentes.isNotEmpty()
    val prefsFreqAluno = remember(idAluno) {
        context.getSharedPreferences(
            "fitcare_freq_aluno_${idAluno ?: 0L}",
            android.content.Context.MODE_PRIVATE
        )
    }
    var datasTreinadas by remember(idAluno) {
        mutableStateOf(
            prefsFreqAluno.getStringSet("datas_treinadas", emptySet<String>())?.toSet()
                ?: emptySet<String>()
        )
    }

    fun registrarTreinoConcluidoHoje(nomeTreino: String = "Treino") {
        val hojeStr = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(Date())
        val agoraMs = System.currentTimeMillis()
        val atualizado = datasTreinadas + hojeStr
        datasTreinadas = atualizado
        prefsFreqAluno.edit().putStringSet("datas_treinadas", atualizado).apply()

        scope.launch(Dispatchers.IO) {
            try {
                val alunoEnt =
                    db.alunoDao().buscarPorIdDireto(idAluno ?: return@launch) ?: return@launch
                val fbId = alunoEnt.firebaseId ?: return@launch
                FirebaseFirestore.getInstance()
                    .collection("alunos")
                    .document(fbId)
                    .collection("eventos_aluno")
                    .document(agoraMs.toString())
                    .set(
                        mapOf(
                            "id" to agoraMs,
                            "tipo" to "Treino",
                            "data" to hojeStr,
                            "titulo" to "Treino concluído: $nomeTreino",
                            "descricao" to "Treino finalizado pelo aluno na Área do Aluno."
                        )
                    )
                    .await()
            } catch (_: Exception) {
            }
        }
    }

    suspend fun aguardarSalvamentos() {
        salvamentosPendentes.values.toList().forEach { it.join() }
        salvamentosPendentes.clear()
    }

    var mostrarNotificacoesAluno by remember { mutableStateOf(false) }
    val uidAlunoLogado = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    var mostrarDialogoAlterarSenhaAluno by remember(uidAlunoLogado) {
        mutableStateOf(
            uidAlunoLogado.isNotBlank() &&
                    prefsSessao.getBoolean("troca_senha_obrigatoria_$uidAlunoLogado", false)
        )
    }

    val prefsNotifAluno = remember {
        context.getSharedPreferences(
            "fitcare_notificacoes_aluno_ui",
            android.content.Context.MODE_PRIVATE
        )
    }
    var idsLidasAluno by remember {
        mutableStateOf(
            prefsNotifAluno.getStringSet("lidas_ids", emptySet())?.toSet()
                ?: emptySet()
        )
    }

    fun marcarNotifAlunoComoLida(chave: String) {
        val novo = idsLidasAluno + chave
        idsLidasAluno = novo
        prefsNotifAluno.edit().putStringSet("lidas_ids", novo).apply()
    }

    val assinaturaTreinos by produceState(
        initialValue = emptyList<Triple<TreinoEntity, String, String>>(),
        key1 = treinosAluno
    ) {
        val lista = mutableListOf<Triple<TreinoEntity, String, String>>()
        for (tr in treinosAluno) {
            val exs = try {
                treinoDao.listarExerciciosDoAluno(tr.id, idAluno ?: 0L).first()
            } catch (e: Exception) {
                emptyList()
            }
            val resumoEx =
                exs.joinToString("|") { "${it.nome}:${it.series}x${it.repeticoes}:${it.carga}:${it.observacoes}" }
            val hash = "${tr.id}${tr.nome}${tr.dataInicio}${tr.dataFim}${resumoEx.hashCode()}"
            val desc = if (exs.isEmpty()) "Ficha disponível (Início: ${tr.dataInicio})"
            else "${exs.size} exercício(s) • Início: ${tr.dataInicio}"
            lista.add(Triple(tr, hash, desc))
        }
        value = lista
    }
    val notifAnamnesesAluno = pendentes.map { anam ->
        Triple(
            "anam${anam.id}${anam.status}",
            "Nova anamnese: ${anam.nomeModelo}",
            "Toque para preencher agora."
        )
    }
    val notifTreinosAluno = assinaturaTreinos.map { (tr, hash, desc) ->
        Triple("treino${tr.id}_$hash", "Treino / exercício atualizado: ${tr.nome}", desc)
    }
    val todasNotificacoesAluno = notifAnamnesesAluno + notifTreinosAluno

    val naoLidasAluno = todasNotificacoesAluno.filter { (chave, _, _) -> chave !in idsLidasAluno }
    androidx.activity.compose.BackHandler(
        enabled = anamneseSelecionadaId != null || treinoSelecionadoAlunoId != null || abaAtualAluno != "DASHBOARD"
    ) {
        when {
            anamneseSelecionadaId != null -> {
                scope.launch {
                    aguardarSalvamentos()
                    anamneseSelecionadaId = null
                    mensagemErro = ""
                }
            }

            treinoSelecionadoAlunoId != null -> {
                treinoSelecionadoAlunoId = null
            }

            abaAtualAluno != "DASHBOARD" -> {
                abaAtualAluno = "DASHBOARD"
            }
        }
    }
    var ultimoToqueVoltarAlunoMs by remember { mutableLongStateOf(0L) }
    val activityAluno = context as? android.app.Activity

    androidx.activity.compose.BackHandler(
        enabled = anamneseSelecionadaId == null &&
                treinoSelecionadoAlunoId == null &&
                abaAtualAluno == "DASHBOARD"
    ) {
        val agora = System.currentTimeMillis()
        if (agora - ultimoToqueVoltarAlunoMs < 2000L) {
            activityAluno?.finish()
        } else {
            ultimoToqueVoltarAlunoMs = agora
            Toast.makeText(
                context,
                "Clique em voltar novamente para fechar o aplicativo",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
    LaunchedEffect(anamneseSelecionadaId, idAluno) {
        val id = anamneseSelecionadaId
        val idDoAluno = idAluno
        if (id != null && idDoAluno != null && idDoAluno > 0L) {
            carregando = true
            mensagemErro = ""
            mensagemSucesso = ""
            try {
                perguntas = anamneseRepository.buscarPerguntas(id)
                val respostasSalvas = respostaRepository.buscarRespostasDaAnamnese(id)
                respostas = respostasSalvas.associate { it.perguntaAtribuidaId to it.resposta }
            } catch (e: Exception) {
                mensagemErro = e.message ?: "Não foi possível carregar a anamnese."
            } finally {
                carregando = false
            }
        } else {
            perguntas = emptyList()
            respostas = emptyMap()
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(corFundo)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
    ) {
// CABEÇALHO: Sino à esquerda | Logo ao centro | Tema (Sol/Lua) + Sair à direita
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(corCabecalhoTopo, corCabecalhoBase)
                    )
                )
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Box(modifier = Modifier.align(Alignment.CenterStart)) {
                IconButton(onClick = { mostrarNotificacoesAluno = true }) {
                    BadgedBox(
                        badge = {
                            if (naoLidasAluno.isNotEmpty()) {
                                Badge(
                                    containerColor = Color(0xFFD32F2F),
                                    contentColor = Color.White
                                ) {
                                    Text(
                                        text = naoLidasAluno.size.toString(),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Notifications,
                            contentDescription = "Notificações do aluno",
                            tint = corDestaque,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
            LogoFitCarePadrao(
                modifier = Modifier.align(Alignment.Center),
                largura = 130.dp,
                altura = 58.dp
            )
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        val novoTema = !temaEscuroAtivoState
                        temaEscuroAtivoState = novoTema
                        prefsSessao.edit().putBoolean("tema_escuro_ativo", novoTema).apply()
                    }
                ) {
                    Icon(
                        imageVector = if (temaEscuroAtivoState) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                        contentDescription = "Alternar tema",
                        tint = corDestaque,
                        modifier = Modifier.size(22.dp)
                    )
                }
                BotaoSairPadrao(
                    onSair = {
                        scope.launch {
                            aguardarSalvamentos()
                            onSair()
                        }
                    }
                )
            }
        }

        val mostrandoDashboardAluno = anamneseSelecionadaId == null &&
                !bloqueadoPorAnamneseObrigatoria &&
                abaAtualAluno == "DASHBOARD"

        if (mostrandoDashboardAluno) {
            val primeiroNomeAluno = SessaoUsuario.usuarioAtual
                ?.nome
                ?.trim()
                ?.takeIf { it.isNotBlank() && !it.contains("@") }
                ?.substringBefore(" ")
                .orEmpty()
            val (nomeProfessor, fotoProfBase64) = infoProfessor
            if (nomeProfessor.isNotBlank() || !fotoProfBase64.isNullOrBlank()) {
                val bitmapProf = remember(fotoProfBase64) {
                    fotoProfBase64?.takeIf { it.isNotBlank() }?.let { b64 ->
                        runCatching {
                            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                ?.asImageBitmap()
                        }.getOrNull()
                    }
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 10.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = corCartao,
                    shadowElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(corCardSecundario),
                            contentAlignment = Alignment.Center
                        ) {
                            if (bitmapProf != null) {
                                Image(
                                    bitmap = bitmapProf,
                                    contentDescription = "Foto do personal",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Person,
                                    contentDescription = null,
                                    tint = corDestaque,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "SEU PERSONAL",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                                color = corDestaque
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = nomeProfessor.ifBlank { "Personal Trainer" },
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = corTextoPrincipal,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (primeiroNomeAluno.isNotBlank()) "ALUNO • ${primeiroNomeAluno.uppercase()}" else "ALUNO",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                    color = corTextoSecundario
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (primeiroNomeAluno.isNotBlank()) "Seja bem-vindo, $primeiroNomeAluno!" else "Seja bem-vindo!",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = corTextoPrincipal
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Acompanhe seus treinos, evolução de cargas e avaliações.",
                    style = MaterialTheme.typography.bodySmall,
                    color = corTextoSecundario
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            if (mensagemSucesso.isNotBlank()) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9))
                ) {
                    Text(
                        text = mensagemSucesso,
                        modifier = Modifier.padding(12.dp),
                        color = Color(0xFF2E7D32),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            if (resolvendoCadastroAluno && (idAluno == null || idAluno <= 0L)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = corDestaque)
                }
            } else if (idAluno == null || idAluno <= 0L) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE))
                ) {
                    Text(
                        text = "Não foi possível identificar o cadastro do aluno. Entre em contato com o profissional.",
                        modifier = Modifier.padding(16.dp),
                        color = Color(0xFFB71C1C)
                    )
                }
            } else if (anamneseSelecionadaId != null) {
                val modoSomenteLeitura = anamneseSelecionada?.status == "RESPONDIDA"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BotaoVoltarPadrao(
                        onVoltar = {
                            scope.launch {
                                aguardarSalvamentos()
                                anamneseSelecionadaId = null
                                mensagemErro = ""
                            }
                        }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = anamneseSelecionada?.nomeModelo ?: "Anamnese",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = corTextoPrincipal,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (carregando) {
                    CircularProgressIndicator(color = corDestaque)
                } else if (modoSomenteLeitura) {
                    perguntas.forEachIndexed { index, pergunta ->
                        val respostaExibida = formatarRespostaAluno(
                            tipoResposta = pergunta.tipoResposta,
                            respostaBruta = respostas[pergunta.id].orEmpty()
                        )
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = corCartao)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = "${index + 1}. ${pergunta.texto}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = corTextoPrincipal
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = respostaExibida.ifBlank { "Não respondida" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = corTextoSecundario
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            anamneseSelecionadaId = null
                            mensagemErro = ""
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("VOLTAR")
                    }
                } else {
                    perguntas.forEach { pergunta ->
                        val respostaAtual = respostas[pergunta.id] ?: ""
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = corCartao)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                CampoRespostaAnamnese(
                                    pergunta = pergunta,
                                    valor = respostaAtual,
                                    corTextoPrincipal = corTextoPrincipal,
                                    onChange = { novaResposta ->
                                        respostas = respostas + (pergunta.id to novaResposta)
                                        mensagemErro = ""
                                        salvamentosPendentes[pergunta.id]?.cancel()
                                        salvamentosPendentes[pergunta.id] = scope.launch {
                                            delay(250)
                                            try {
                                                respostaRepository.salvarRespostaDoAluno(
                                                    alunoId = idAluno,
                                                    perguntaId = pergunta.id,
                                                    resposta = novaResposta
                                                )
                                            } catch (e: Exception) {
                                                mensagemErro =
                                                    e.message ?: "Erro ao salvar resposta."
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    val perguntasObrigatoriasPendentes = perguntas.count { pergunta ->
                        pergunta.obrigatoria && !respostaEstaPreenchida(
                            pergunta.tipoResposta,
                            respostas[pergunta.id]
                        )
                    }
                    if (perguntasObrigatoriasPendentes > 0) {
                        Text(
                            text = "Ainda faltam $perguntasObrigatoriasPendentes pergunta(s) obrigatória(s).",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                try {
                                    carregando = true
                                    mensagemErro = ""
                                    aguardarSalvamentos()
                                    val todasDoRoom =
                                        anamneseRepository.buscarPerguntas(anamneseSelecionadaId!!)
                                    val respostasPorTexto = perguntas.associate { p ->
                                        p.texto.trim().lowercase() to (respostas[p.id] ?: "")
                                    }
                                    for (pRoom in todasDoRoom) {
                                        val respVal = respostas[pRoom.id]
                                            ?: respostasPorTexto[pRoom.texto.trim().lowercase()]
                                            ?: ""
                                        respostaRepository.salvarRespostaDoAluno(
                                            alunoId = idAluno,
                                            perguntaId = pRoom.id,
                                            resposta = respVal
                                        )
                                    }
                                    respostaRepository.concluirDoAluno(
                                        alunoId = idAluno,
                                        anamneseId = anamneseSelecionadaId!!
                                    )
                                    sincronizarAcompanhamentoAlunoComRespostas(
                                        alunoId = idAluno,
                                        alunoRepository = alunoRepository,
                                        perguntas = perguntas,
                                        respostas = respostas
                                    )
                                    withContext(Dispatchers.IO) {
                                        try {
                                            val syncService =
                                                FirestoreSyncService(db.usuarioDao(), db)
                                            syncService.sincronizarAnamnesesAtribuidasDoAluno()
                                            syncService.sincronizarTreinosDoAluno()
                                        } catch (_: Exception) {
                                        }
                                    }
                                    AlunoSyncWorker.agendar(context)
                                    anamneseSelecionadaId = null
                                    perguntas = emptyList()
                                    respostas = emptyMap()
                                    abaAtualAluno = "DASHBOARD"
                                    mensagemSucesso =
                                        "Anamnese concluída! Seu acesso está liberado."
                                } catch (e: Exception) {
                                    mensagemErro =
                                        e.message ?: "Não foi possível concluir a anamnese."
                                } finally {
                                    carregando = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !carregando && perguntas.isNotEmpty() && perguntasObrigatoriasPendentes == 0
                    ) {
                        Text("CONCLUIR ANAMNESE")
                    }
                }
            } else if (bloqueadoPorAnamneseObrigatoria) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Acesso bloqueado",
                            tint = Color(0xFFB17B00),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Preenchimento obrigatório: conclua sua anamnese pendente abaixo para liberar o acesso ao seu dashboard de treinos, evolução e documentos.",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF6D4C00)
                        )
                    }
                }
                pendentes.forEach { anamnese ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = corCartao)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = anamnese.nomeModelo,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = corTextoPrincipal
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (anamnese.status == "EM_ANDAMENTO") "Preenchimento iniciado" else "Aguardando preenchimento inicial",
                                style = MaterialTheme.typography.bodySmall,
                                color = corTextoSecundario
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = { anamneseSelecionadaId = anamnese.id },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (anamnese.status == "EM_ANDAMENTO") "CONTINUAR PREENCHIMENTO" else "PREENCHER ANAMNESE")
                            }
                        }
                    }
                }
            } else {
                when (abaAtualAluno) {
                    "DASHBOARD" -> {
                        CartaoFrequenciaSemanalAluno(
                            datasTreinadas = datasTreinadas,
                            corCartao = corCartao,
                            corTextoPrincipal = corTextoPrincipal,
                            corTextoSecundario = corTextoSecundario,
                            corDestaque = corDestaque
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Acesso rápido",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = corTextoPrincipal
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CartaoMenuAluno(
                                modifier = Modifier.weight(1f),
                                titulo = "Meus Treinos",
                                subtitulo = "${treinosAluno.size} ficha(s) ativa(s)",
                                icone = Icons.Filled.FitnessCenter,
                                corFundo = corCartao,
                                corDestaque = corDestaque,
                                corTextoPrincipal = corTextoPrincipal,
                                corTextoSecundario = corTextoSecundario,
                                onClick = {
                                    treinoSelecionadoAlunoId = null
                                    abaAtualAluno = "TREINOS"
                                }
                            )
                            CartaoMenuAluno(
                                modifier = Modifier.weight(1f),
                                titulo = "Anamneses",
                                subtitulo = "${anamneses.size} avaliação(ões)",
                                icone = Icons.Filled.Assignment,
                                corFundo = corCartao,
                                corDestaque = Color(0xFF36844A),
                                corTextoPrincipal = corTextoPrincipal,
                                corTextoSecundario = corTextoSecundario,
                                onClick = { abaAtualAluno = "ANAMNESES" }
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CartaoMenuAluno(
                                modifier = Modifier.weight(1f),
                                titulo = "Progresso de Cargas",
                                subtitulo = "Evolução por exercício",
                                icone = Icons.Filled.ShowChart,
                                corFundo = corCartao,
                                corDestaque = Color(0xFFE5A50A),
                                corTextoPrincipal = corTextoPrincipal,
                                corTextoSecundario = corTextoSecundario,
                                onClick = { abaAtualAluno = "PROGRESSO" }
                            )
                            CartaoMenuAluno(
                                modifier = Modifier.weight(1f),
                                titulo = "Documentos",
                                subtitulo = "${documentos.size} arquivo(s) enviado(s)",
                                icone = Icons.Filled.FolderOpen,
                                corFundo = corCartao,
                                corDestaque = Color(0xFF5B9BD5),
                                corTextoPrincipal = corTextoPrincipal,
                                corTextoSecundario = corTextoSecundario,
                                onClick = { abaAtualAluno = "DOCUMENTOS" }
                            )
                        }
                        if (macrociclosAluno.isNotEmpty() || dadosPeriodizacaoRemota != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { abaAtualAluno = "PERIODIZACAO" },
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = corCartao),
                                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .background(
                                                corDestaque.copy(alpha = 0.15f),
                                                RoundedCornerShape(10.dp)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.CalendarMonth,
                                            contentDescription = "Planejamento e Periodização",
                                            tint = corDestaque,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Planejamento e Periodização",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = corTextoPrincipal
                                        )
                                        Text(
                                            text = "Acompanhe suas fases e semanas de treino",
                                            fontSize = 11.sp,
                                            color = corTextoSecundario
                                        )
                                    }
                                    Text(
                                        text = "›",
                                        fontSize = 22.sp,
                                        color = corTextoSecundario
                                    )
                                }
                            }
                        }
                    }

                    "TREINOS" -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BotaoVoltarPadrao(
                                onVoltar = {
                                    if (treinoSelecionadoAluno != null) {
                                        treinoSelecionadoAlunoId = null
                                    } else {
                                        abaAtualAluno = "DASHBOARD"
                                    }
                                }
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = treinoSelecionadoAluno?.nome ?: "Meus Treinos",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = corTextoPrincipal,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))

                        if (treinoSelecionadoAluno != null) {
                            val tr = treinoSelecionadoAluno!!
                            val exerciciosDoTreino by treinoDao
                                .listarExerciciosDoAluno(tr.id, idAluno)
                                .collectAsState(initial = emptyList())

                            var mostrarDialogoDorAluno by remember { mutableStateOf(false) }
                            var mostrarResumoConclusao by remember { mutableStateOf(false) }
                            var resumoDuracaoSeg by remember { mutableLongStateOf(0L) }
                            var resumoExerciciosConcluidos by remember {
                                mutableStateOf<List<String>>(
                                    emptyList()
                                )
                            }
                            var resumoProgressaoCarga by remember {
                                mutableStateOf<List<String>>(
                                    emptyList()
                                )
                            }
                            val seriesFeitasSessao =
                                remember { mutableStateMapOf<String, Boolean>() }
                            var exercicioEmExecucaoSeries by remember {
                                mutableStateOf<ExercicioEntity?>(
                                    null
                                )
                            }
                            var timerDescansoSegundos by remember { mutableStateOf<Int?>(null) }
                            var timerDescansoTitulo by remember { mutableStateOf("") }

                            // Usa as prefsTreinoAtivo declaradas no topo (Lote 1)
                            var inicioTreinoMs by remember(tr.id) {
                                mutableLongStateOf(prefsTreinoAtivo.getLong("inicio_${tr.id}", 0L))
                            }
                            val treinoAtivo = inicioTreinoMs > 0L

                            if (treinoAtivo) {
                                var segundosPassados by remember(inicioTreinoMs) {
                                    mutableLongStateOf(
                                        ((System.currentTimeMillis() - inicioTreinoMs) / 1000L).coerceAtLeast(
                                            0L
                                        )
                                    )
                                }
                                LaunchedEffect(inicioTreinoMs) {
                                    while (true) {
                                        delay(1000L)
                                        segundosPassados =
                                            ((System.currentTimeMillis() - inicioTreinoMs) / 1000L).coerceAtLeast(
                                                0L
                                            )
                                    }
                                }
                                val mins = segundosPassados / 60
                                val segs = segundosPassados % 60
                                Text(
                                    text = String.format(
                                        Locale.ROOT,
                                        "⏱ Tempo de execução: %02d:%02d",
                                        mins,
                                        segs
                                    ),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = corTextoSecundario,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 6.dp),
                                    textAlign = TextAlign.Center
                                )
                            }

                            Button(
                                onClick = {
                                    if (!treinoAtivo) {
                                        // === INICIAR TREINO (Lote 1) ===
                                        val agora = System.currentTimeMillis()
                                        inicioTreinoMs = agora
                                        prefsTreinoAtivo.edit().putLong("inicio_${tr.id}", agora)
                                            .apply()

                                        treinoEmExecucao = true
                                        treinoSelecionadoAlunoId = tr.id
                                        abaAtualAluno = "TREINOS"

                                        prefsExecucaoAluno.edit()
                                            .putBoolean("em_execucao", true)
                                            .putLong("treino_selecionado", tr.id)
                                            .putString("aba_atual", "TREINOS")
                                            .remove("concluidos_${tr.id}")
                                            .apply()

                                        exerciciosConcluidosSessao.clear()
                                    } else {
                                        // === FINALIZAR TREINO (Lote 4) ===
                                        val duracao = if (inicioTreinoMs > 0L) {
                                            ((System.currentTimeMillis() - inicioTreinoMs) / 1000L).coerceAtLeast(
                                                0L
                                            )
                                        } else 0L
                                        resumoDuracaoSeg = duracao
                                        val concluidosIds =
                                            exerciciosConcluidosSessao.filter { it.value }.keys
                                        resumoExerciciosConcluidos = exerciciosDoTreino
                                            .filter { it.id in concluidosIds }
                                            .map { it.nome }
                                        resumoProgressaoCarga = exerciciosDoTreino
                                            .filter { it.carga.isNotBlank() }
                                            .map { "${it.nome}: ${it.carga}" }
                                        mostrarResumoConclusao = true
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (treinoAtivo) Color(0xFF36844A) else Color(
                                        0xFF002B5C
                                    ),
                                    contentColor = Color.White
                                )
                            ) {
                                Text(
                                    text = if (treinoAtivo) "✓ FINALIZAR TREINO DE HOJE" else "▶ INICIAR TREINO",
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            if (mostrarResumoConclusao) {
                                DialogoResumoConclusaoTreino(
                                    nomeTreino = tr.nome,
                                    duracaoSegundos = resumoDuracaoSeg,
                                    progressaoCarga = resumoProgressaoCarga,
                                    corCartao = corCartao,
                                    corTextoPrincipal = corTextoPrincipal,
                                    corTextoSecundario = corTextoSecundario,
                                    onRegistrarDor = {
                                        mostrarResumoConclusao = false
                                        mostrarDialogoDorAluno = true
                                    },
                                    onFecharSemFinalizar = {
                                        mostrarResumoConclusao = false
                                    },
                                    onConcluir = {
                                        mostrarResumoConclusao = false
                                        registrarTreinoConcluidoHoje(tr.nome)
                                        inicioTreinoMs = 0L
                                        prefsTreinoAtivo.edit().remove("inicio_${tr.id}").apply()
                                        treinoEmExecucao = false
                                        treinoSelecionadoAlunoId = null
                                        prefsExecucaoAluno.edit()
                                            .putBoolean("em_execucao", false)
                                            .remove("concluidos_${tr.id}")
                                            .remove("treino_selecionado")
                                            .putString("aba_atual", "TREINOS")
                                            .apply()
                                        exerciciosConcluidosSessao.clear()
                                        Toast.makeText(
                                            context,
                                            "Treino concluído e enviado ao professor!",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                )
                            }

                            timerDescansoSegundos?.let { segsIniciais ->
                                DialogoTimerDescanso(
                                    titulo = timerDescansoTitulo.ifBlank { "Descanso" },
                                    segundosIniciais = segsIniciais,
                                    onFechar = { timerDescansoSegundos = null }
                                )
                            }

                            exercicioEmExecucaoSeries?.let { exExec ->
                                DialogoExecucaoSeriesExercicio(
                                    exercicio = exExec,
                                    secundario = SubstituicaoExercicio.obterSecundario(exExec.observacoes),
                                    terciario = SubstituicaoExercicio.obterTerciario(exExec.observacoes),
                                    seriesFeitas = seriesFeitasSessao,
                                    onConcluirExercicio = {
                                        exerciciosConcluidosSessao[exExec.id] = true
                                        val chaveConc = "concluidos_${tr.id}"
                                        val salvosConc = prefsExecucaoAluno
                                            .getStringSet(chaveConc, emptySet())
                                            .orEmpty().toMutableSet()
                                        salvosConc.add(exExec.id.toString())
                                        prefsExecucaoAluno.edit()
                                            .putStringSet(chaveConc, salvosConc)
                                            .apply()
                                    },
                                    corCartao = corCartao,
                                    corTextoPrincipal = corTextoPrincipal,
                                    corTextoSecundario = corTextoSecundario,
                                    corDestaque = corDestaque,
                                    onIniciarTimer = { titulo, segs ->
                                        timerDescansoTitulo = titulo
                                        timerDescansoSegundos = segs
                                    },
                                    onFechar = { exercicioEmExecucaoSeries = null }
                                )
                            }

                            if (treinoAtivo) {
                                Spacer(modifier = Modifier.height(10.dp))
                                OutlinedButton(
                                    onClick = { mostrarDialogoDorAluno = true },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("+ Novo registro", fontWeight = FontWeight.Bold)
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Opcional: utilize este botão caso sinta alguma dor ou desconforto durante a execução deste treino.",
                                    fontSize = 11.sp,
                                    color = corTextoSecundario
                                )
                            }

                            if (mostrarDialogoDorAluno) {
                                var dataDor by remember {
                                    mutableStateOf(
                                        SimpleDateFormat(
                                            "dd/MM/yyyy",
                                            Locale("pt", "BR")
                                        ).format(Date())
                                    )
                                }
                                var tituloDor by remember { mutableStateOf("") }
                                var descDor by remember { mutableStateOf("") }
                                var intensidadeDor by remember { mutableStateOf("") }
                                var localDor by remember { mutableStateOf("") }
                                var momentoDor by remember { mutableStateOf("") }
                                var relacaoDor by remember { mutableStateOf("Durante o treino: ${tr.nome}") }
                                var limitacoesDor by remember { mutableStateOf("") }
                                var erroDor by remember { mutableStateOf("") }

                                AlertDialog(
                                    onDismissRequest = { mostrarDialogoDorAluno = false },
                                    title = { Text("Novo registro • Dor / desconforto") },
                                    text = {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 420.dp)
                                                .verticalScroll(rememberScrollState()),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedTextField(
                                                value = dataDor,
                                                onValueChange = { dataDor = it },
                                                label = { Text("Data") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = tituloDor,
                                                onValueChange = { tituloDor = it },
                                                label = { Text("Título *") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = descDor,
                                                onValueChange = { descDor = it },
                                                label = { Text("Descrição / observação") },
                                                minLines = 2,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = intensidadeDor,
                                                onValueChange = {
                                                    intensidadeDor =
                                                        it.filter(Char::isDigit).take(2)
                                                },
                                                label = { Text("Intensidade (0 a 10) *") },
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = localDor,
                                                onValueChange = { localDor = it },
                                                label = { Text("Localização da dor") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = momentoDor,
                                                onValueChange = { momentoDor = it },
                                                label = { Text("Momento da ocorrência") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = relacaoDor,
                                                onValueChange = { relacaoDor = it },
                                                label = { Text("Relação com o treinamento") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = limitacoesDor,
                                                onValueChange = { limitacoesDor = it },
                                                label = { Text("Limitações") },
                                                minLines = 2,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            if (erroDor.isNotBlank()) {
                                                Text(
                                                    erroDor,
                                                    color = MaterialTheme.colorScheme.error,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                    },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            val intVal = intensidadeDor.toIntOrNull()
                                            if (tituloDor.isBlank()) {
                                                erroDor = "Informe um título."
                                                return@TextButton
                                            }
                                            if (intVal == null || intVal !in 0..10) {
                                                erroDor = "Intensidade deve ser de 0 a 10."
                                                return@TextButton
                                            }
                                            val evId = System.currentTimeMillis()
                                            scope.launch(Dispatchers.IO) {
                                                try {
                                                    val alunoEnt =
                                                        db.alunoDao().buscarPorIdDireto(idAluno)
                                                            ?: return@launch
                                                    val fbId = alunoEnt.firebaseId ?: return@launch
                                                    FirebaseFirestore.getInstance()
                                                        .collection("alunos")
                                                        .document(fbId)
                                                        .collection("eventos_aluno")
                                                        .document(evId.toString())
                                                        .set(
                                                            mapOf(
                                                                "id" to evId,
                                                                "tipo" to "Dor / desconforto",
                                                                "data" to dataDor.trim(),
                                                                "titulo" to tituloDor.trim(),
                                                                "descricao" to descDor.trim(),
                                                                "intensidade" to intVal,
                                                                "localizacao" to localDor.trim(),
                                                                "momentoOcorrencia" to momentoDor.trim(),
                                                                "relacaoTreinamento" to relacaoDor.trim(),
                                                                "limitacoes" to limitacoesDor.trim()
                                                            )
                                                        )
                                                        .await()
                                                    withContext(Dispatchers.Main) {
                                                        mostrarDialogoDorAluno = false
                                                        Toast.makeText(
                                                            context,
                                                            "Registro de dor enviado ao professor!",
                                                            Toast.LENGTH_LONG
                                                        ).show()
                                                    }
                                                } catch (_: Exception) {
                                                }
                                            }
                                        }) { Text("Salvar registro") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = {
                                            mostrarDialogoDorAluno = false
                                        }) { Text("Cancelar") }
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            var videoEmReproducao by remember {
                                mutableStateOf<Triple<String, String, String>?>(
                                    null
                                )
                            }
                            exerciciosDoTreino.sortedBy { it.ordem }.forEachIndexed { index, ex ->
                                val concluido = exerciciosConcluidosSessao[ex.id] == true
                                val subMatch = remember(ex.observacoes) {
                                    Regex("\\[SUB:([^|\\]]+)\\|?([^\\]]*)\\]").find(ex.observacoes)
                                }
                                val nomeSubstituto =
                                    subMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
                                val videoSubstituto =
                                    subMatch?.groupValues?.getOrNull(2)?.trim().orEmpty()
                                val usandoSubstituto =
                                    exerciciosSubstituidosAtivos[ex.id] == true && nomeSubstituto.isNotBlank()
                                val nomeExibidoAluno =
                                    if (usandoSubstituto) nomeSubstituto else ex.nome
                                val videoExibidoAluno = remember(ex.id, usandoSubstituto, videoSubstituto, ex.videoUrl, ex.nome, nomeExibidoAluno) {
                                    when {
                                        usandoSubstituto && videoSubstituto.isNotBlank() -> videoSubstituto
                                        ex.videoUrl.isNotBlank() -> ex.videoUrl
                                        else -> CatalogoExerciciosStorage.videoDoCatalogo(context, nomeExibidoAluno)
                                    }
                                }
                                val secEx = remember(ex.observacoes) {
                                    SubstituicaoExercicio.obterSecundario(ex.observacoes)
                                }
                                val terEx = remember(ex.observacoes) {
                                    SubstituicaoExercicio.obterTerciario(ex.observacoes)
                                }
                                val descansoExibido = remember(ex.observacoes) {
                                    SubstituicaoExercicio.descansoDe(ex.observacoes)
                                }
                                val obsExibidaAluno = remember(ex.observacoes) {
                                    SubstituicaoExercicio.restoSemDescanso(ex.observacoes)
                                }

                                if (secEx != null) {
                                    // CARD AGRUPADO BI-SET / SUPER-SET (2 quadradinhos) OU TRI-SET (3) LADO A LADO
                                    val corBadge = when (secEx.tipo) {
                                        "BISET" -> Color(0xFF1B8A5A)
                                        "TRISET" -> Color(0xFF7C3AED)
                                        else -> Color(0xFFD97706)
                                    }
                                    val rotuloBadge = when (secEx.tipo) {
                                        "BISET" -> "Bi-set"
                                        "TRISET" -> "Tri-set"
                                        else -> "Super-set"
                                    }
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 12.dp),
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (concluido) Color(0xFF36844A).copy(
                                                alpha = 0.14f
                                            ) else corCartao
                                        )
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    if (treinoAtivo) {
                                                        Checkbox(
                                                            checked = concluido,
                                                            onCheckedChange = { marcado ->
                                                                exerciciosConcluidosSessao[ex.id] =
                                                                    marcado
                                                                val chave = "concluidos_${tr.id}"
                                                                val salvos = prefsExecucaoAluno
                                                                    .getStringSet(chave, emptySet())
                                                                    .orEmpty().toMutableSet()
                                                                if (marcado) salvos.add(ex.id.toString())
                                                                else salvos.remove(ex.id.toString())
                                                                prefsExecucaoAluno.edit()
                                                                    .putStringSet(chave, salvos)
                                                                    .apply()
                                                            }
                                                        )
                                                    }
                                                    Surface(
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = corBadge
                                                    ) {
                                                        Text(
                                                            text = rotuloBadge,
                                                            color = Color.White,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(
                                                                horizontal = 10.dp,
                                                                vertical = 4.dp
                                                            )
                                                        )
                                                    }
                                                }
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    if (descansoExibido.isNotBlank()) {
                                                        Text(
                                                            text = "⏱ Descanso: $descansoExibido",
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = corTextoSecundario
                                                        )
                                                    }
                                                    if (treinoAtivo) {
                                                        IconButton(
                                                            onClick = {
                                                                exercicioEmExecucaoSeries = ex
                                                            },
                                                            modifier = Modifier.size(36.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Filled.Timer,
                                                                contentDescription = "Executar séries com timer",
                                                                tint = corDestaque,
                                                                modifier = Modifier.size(20.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            // Dois quadradinhos lado a lado (deslizáveis)
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                // Quadrado 1: Exercício Principal
                                                Surface(
                                                    modifier = Modifier.width(245.dp),
                                                    shape = RoundedCornerShape(12.dp),
                                                    color = corCardSecundario
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(12.dp),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(
                                                                8.dp
                                                            )
                                                        ) {
                                                            if (videoExibidoAluno.isNotBlank()) {
                                                                val tipoVid = ex.videoTipo.ifBlank {
                                                                    if (videoExibidoAluno.startsWith(
                                                                            "/"
                                                                        )
                                                                    ) "LOCAL" else "LINK"
                                                                }
                                                                CardPreviewVideoExercicio(
                                                                    tituloExercicio = nomeExibidoAluno,
                                                                    videoUrl = videoExibidoAluno,
                                                                    videoTipo = tipoVid,
                                                                    modifier = Modifier.size(64.dp),
                                                                    onAbrirPlayer = {
                                                                        videoEmReproducao = Triple(
                                                                            nomeExibidoAluno,
                                                                            videoExibidoAluno,
                                                                            tipoVid
                                                                        )
                                                                    }
                                                                )
                                                            }
                                                            Column(modifier = Modifier.weight(1f)) {
                                                                Text(
                                                                    text = "1. $nomeExibidoAluno",
                                                                    fontSize = 14.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = corTextoPrincipal,
                                                                    maxLines = 2
                                                                )
                                                                Text(
                                                                    text = "${ex.series} séries • ${ex.repeticoes}",
                                                                    fontSize = 12.sp,
                                                                    color = corTextoSecundario
                                                                )
                                                                Text(
                                                                    text = "Carga: ${ex.carga.ifBlank { "-" }}",
                                                                    fontSize = 11.sp,
                                                                    color = corDestaque,
                                                                    fontWeight = FontWeight.SemiBold
                                                                )
                                                            }
                                                        }
                                                        if (obsExibidaAluno.isNotBlank()) {
                                                            Text(
                                                                text = "Instruções do professor: $obsExibidaAluno",
                                                                fontSize = 11.sp,
                                                                color = corTextoSecundario
                                                            )
                                                        }
                                                        OutlinedButton(
                                                            onClick = {
                                                                editandoSecundarioCarga = false
                                                                editandoTerciarioCarga = false
                                                                exercicioEditandoCarga = ex
                                                            },
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .height(34.dp),
                                                            contentPadding = PaddingValues(
                                                                horizontal = 8.dp,
                                                                vertical = 2.dp
                                                            )
                                                        ) {
                                                            Icon(
                                                                Icons.Default.Edit,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(14.dp)
                                                            )
                                                            Spacer(Modifier.width(4.dp))
                                                            Text(
                                                                "Atualizar carga",
                                                                fontSize = 11.sp
                                                            )
                                                        }
                                                    }
                                                }
// Quadrado 2: Exercício Conjugado (Bi-set / Super-set)
                                                Surface(
                                                    modifier = Modifier.width(245.dp),
                                                    shape = RoundedCornerShape(12.dp),
                                                    color = corCardSecundario
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(12.dp),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(
                                                                8.dp
                                                            )
                                                        ) {
                                                            val videoSec = secEx.videoUrl.ifBlank {
                                                                CatalogoExerciciosStorage.videoDoCatalogo(context, secEx.nome)
                                                            }
                                                            if (videoSec.isNotBlank()) {
                                                                val tipoVid2 =
                                                                    secEx.videoTipo.ifBlank {
                                                                        if (videoSec.startsWith("/")) "LOCAL" else "LINK"
                                                                    }
                                                                CardPreviewVideoExercicio(
                                                                    tituloExercicio = secEx.nome,
                                                                    videoUrl = videoSec,
                                                                    videoTipo = tipoVid2,
                                                                    modifier = Modifier.size(64.dp),
                                                                    onAbrirPlayer = {
                                                                        videoEmReproducao = Triple(
                                                                            secEx.nome,
                                                                            videoSec,
                                                                            tipoVid2
                                                                        )
                                                                    }
                                                                )
                                                            }
                                                            Column(modifier = Modifier.weight(1f)) {
                                                                Text(
                                                                    text = "2. ${secEx.nome}",
                                                                    fontSize = 14.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = corTextoPrincipal,
                                                                    maxLines = 2
                                                                )
                                                                Text(
                                                                    text = "${secEx.series} séries • ${secEx.repeticoes}",
                                                                    fontSize = 12.sp,
                                                                    color = corTextoSecundario
                                                                )
                                                                Text(
                                                                    text = "Carga: ${secEx.carga.ifBlank { "-" }}",
                                                                    fontSize = 11.sp,
                                                                    color = corDestaque,
                                                                    fontWeight = FontWeight.SemiBold
                                                                )
                                                            }
                                                        }
                                                        val instrSec = SubstituicaoExercicio
                                                            .instrucoesDoProfessor(secEx.observacoes)
                                                        val obsAlunoSec = SubstituicaoExercicio
                                                            .obsDoAluno(secEx.observacoes)
                                                        if (instrSec.isNotBlank()) {
                                                            Text(
                                                                text = "Instruções do professor: $instrSec",
                                                                fontSize = 11.sp,
                                                                color = corTextoSecundario
                                                            )
                                                        }
                                                        if (obsAlunoSec.isNotBlank()) {
                                                            Text(
                                                                text = "Sua observação: $obsAlunoSec",
                                                                fontSize = 11.sp,
                                                                color = corTextoSecundario
                                                            )
                                                        }
                                                        OutlinedButton(
                                                            onClick = {
                                                                editandoSecundarioCarga = true
                                                                editandoTerciarioCarga = false
                                                                exercicioEditandoCarga = ex
                                                            },
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .height(34.dp),
                                                            contentPadding = PaddingValues(
                                                                horizontal = 8.dp,
                                                                vertical = 2.dp
                                                            )
                                                        ) {
                                                            Icon(
                                                                Icons.Default.Edit,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(14.dp)
                                                            )
                                                            Spacer(Modifier.width(4.dp))
                                                            Text(
                                                                "Atualizar carga",
                                                                fontSize = 11.sp
                                                            )
                                                        }
                                                    }
                                                }
                                                // Quadrado 3: 3º exercício do Tri-set
                                                if (terEx != null) {
                                                    Surface(
                                                        modifier = Modifier.width(245.dp),
                                                        shape = RoundedCornerShape(12.dp),
                                                        color = corCardSecundario
                                                    ) {
                                                        Column(
                                                            modifier = Modifier.padding(12.dp),
                                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Row(
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                            ) {
                                                                val videoTer = terEx.videoUrl.ifBlank {
                                                                    CatalogoExerciciosStorage.videoDoCatalogo(context, terEx.nome)
                                                                }
                                                                if (videoTer.isNotBlank()) {
                                                                    val tipoVid3 = terEx.videoTipo.ifBlank {
                                                                        if (videoTer.startsWith("/")) "LOCAL" else "LINK"
                                                                    }
                                                                    CardPreviewVideoExercicio(
                                                                        tituloExercicio = terEx.nome,
                                                                        videoUrl = videoTer,
                                                                        videoTipo = tipoVid3,
                                                                        modifier = Modifier.size(64.dp),
                                                                        onAbrirPlayer = {
                                                                            videoEmReproducao = Triple(
                                                                                terEx.nome,
                                                                                videoTer,
                                                                                tipoVid3
                                                                            )
                                                                        }
                                                                    )
                                                                }
                                                                Column(modifier = Modifier.weight(1f)) {
                                                                    Text(
                                                                        text = "3. ${terEx.nome}",
                                                                        fontSize = 14.sp,
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = corTextoPrincipal,
                                                                        maxLines = 2
                                                                    )
                                                                    Text(
                                                                        text = "${terEx.series} séries • ${terEx.repeticoes}",
                                                                        fontSize = 12.sp,
                                                                        color = corTextoSecundario
                                                                    )
                                                                    Text(
                                                                        text = "Carga: ${terEx.carga.ifBlank { "-" }}",
                                                                        fontSize = 11.sp,
                                                                        color = corDestaque,
                                                                        fontWeight = FontWeight.SemiBold
                                                                    )
                                                                }
                                                            }
                                                            val instrTer = SubstituicaoExercicio
                                                                .instrucoesDoProfessor(terEx.observacoes)
                                                            val obsAlunoTer = SubstituicaoExercicio
                                                                .obsDoAluno(terEx.observacoes)
                                                            if (instrTer.isNotBlank()) {
                                                                Text(
                                                                    text = "Instruções do professor: $instrTer",
                                                                    fontSize = 11.sp,
                                                                    color = corTextoSecundario
                                                                )
                                                            }
                                                            if (obsAlunoTer.isNotBlank()) {
                                                                Text(
                                                                    text = "Sua observação: $obsAlunoTer",
                                                                    fontSize = 11.sp,
                                                                    color = corTextoSecundario
                                                                )
                                                            }
                                                            OutlinedButton(
                                                                onClick = {
                                                                    editandoSecundarioCarga = false
                                                                    editandoTerciarioCarga = true
                                                                    exercicioEditandoCarga = ex
                                                                },
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .height(34.dp),
                                                                contentPadding = PaddingValues(
                                                                    horizontal = 8.dp,
                                                                    vertical = 2.dp
                                                                )
                                                            ) {
                                                                Icon(
                                                                    Icons.Default.Edit,
                                                                    contentDescription = null,
                                                                    modifier = Modifier.size(14.dp)
                                                                )
                                                                Spacer(Modifier.width(4.dp))
                                                                Text(
                                                                    "Atualizar carga",
                                                                    fontSize = 11.sp
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    // CARD PADRÃO DE EXERCÍCIO ÚNICO
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 10.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (concluido) Color(0xFF36844A).copy(
                                                alpha = 0.14f
                                            ) else corCartao
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    if (treinoAtivo) {
                                                        Checkbox(
                                                            checked = concluido,
                                                            onCheckedChange = { marcado ->
                                                                exerciciosConcluidosSessao[ex.id] =
                                                                    marcado
                                                                val chave = "concluidos_${tr.id}"
                                                                val salvos = prefsExecucaoAluno
                                                                    .getStringSet(chave, emptySet())
                                                                    .orEmpty().toMutableSet()
                                                                if (marcado) salvos.add(ex.id.toString())
                                                                else salvos.remove(ex.id.toString())
                                                                prefsExecucaoAluno.edit()
                                                                    .putStringSet(chave, salvos)
                                                                    .apply()
                                                            }
                                                        )
                                                    }
                                                    Text(
                                                        text = "${index + 1}. $nomeExibidoAluno",
                                                        fontSize = 15.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = corTextoPrincipal,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                        IconButton(
                                                            onClick = {
                                                                editandoSecundarioCarga = false
                                                                editandoTerciarioCarga = false
                                                                exercicioEditandoCarga = ex
                                                            },
                                                            modifier = Modifier.size(36.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Edit,
                                                                contentDescription = "Atualizar carga e observações",
                                                                tint = corDestaque
                                                            )
                                                        }
                                                        if (treinoAtivo) {
                                                            IconButton(
                                                                onClick = {
                                                                    exercicioEmExecucaoSeries = ex
                                                                },
                                                                modifier = Modifier.size(36.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Filled.Timer,
                                                                    contentDescription = "Executar séries com timer",
                                                                    tint = corDestaque,
                                                                    modifier = Modifier.size(20.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                                Text(
                                                    text = "Séries: ${ex.series} × ${ex.repeticoes}",
                                                    fontSize = 13.sp,
                                                    color = corTextoPrincipal
                                                )
                                                Text(
                                                    text = "Carga: ${ex.carga.ifBlank { "Não informada" }}",
                                                    fontSize = 12.sp,
                                                    color = corTextoSecundario
                                                )
                                                if (descansoExibido.isNotBlank()) {
                                                    Text(
                                                        text = "⏱ Descanso: $descansoExibido",
                                                        fontSize = 12.sp,
                                                        color = corDestaque,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                                if (nomeSubstituto.isNotBlank()) {
                                                    Spacer(modifier = Modifier.height(6.dp))
                                                    Surface(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clickable {
                                                                exerciciosSubstituidosAtivos[ex.id] =
                                                                    !usandoSubstituto
                                                            },
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = corDestaque.copy(alpha = 0.14f)
                                                    ) {
                                                        Text(
                                                            text = if (usandoSubstituto) {
                                                                "⇄ Voltar para o exercício original (${ex.nome})"
                                                            } else {
                                                                "Deseja substituir esse exercício? → $nomeSubstituto"
                                                            },
                                                            modifier = Modifier.padding(
                                                                horizontal = 10.dp,
                                                                vertical = 6.dp
                                                            ),
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = corDestaque
                                                        )
                                                    }
                                                }
                                                if (obsExibidaAluno.isNotBlank()) {
                                                    Spacer(modifier = Modifier.height(4.dp))
                                                    Text(
                                                        text = "Instruções do professor: $obsExibidaAluno",
                                                        fontSize = 12.sp,
                                                        color = corTextoSecundario
                                                    )
                                                }
                                            }
                                            if (videoExibidoAluno.isNotBlank()) {
                                                val tipoVid = ex.videoTipo.ifBlank {
                                                    if (videoExibidoAluno.startsWith("/")) "LOCAL" else "LINK"
                                                }
                                                CardPreviewVideoExercicio(
                                                    tituloExercicio = nomeExibidoAluno,
                                                    videoUrl = videoExibidoAluno,
                                                    videoTipo = tipoVid,
                                                    modifier = Modifier
                                                        .width(102.dp)
                                                        .height(138.dp),
                                                    onAbrirPlayer = {
                                                        videoEmReproducao = Triple(
                                                            nomeExibidoAluno,
                                                            videoExibidoAluno,
                                                            tipoVid
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            videoEmReproducao?.let { (titulo, url, tipo) ->
                                DialogoPlayerVideoExercicio(
                                    tituloExercicio = titulo,
                                    videoUrl = url,
                                    videoTipo = tipo,
                                    onFechar = { videoEmReproducao = null }
                                )
                            }
                            exercicioEditandoCarga?.let { exAlvo ->
                                val obsSemTags =
                                    SubstituicaoExercicio.obsParaEdicao(exAlvo.observacoes)
                                val secAlvo = if (editandoSecundarioCarga) {
                                    SubstituicaoExercicio.obterSecundario(exAlvo.observacoes)
                                } else if (editandoTerciarioCarga) {
                                    SubstituicaoExercicio.obterTerciario(exAlvo.observacoes)
                                } else null
                                val nomeAlvoCarga = secAlvo?.nome ?: exAlvo.nome
                                val descansoPrescrito =
                                    if (secAlvo != null) "" else SubstituicaoExercicio.descansoDe(
                                        exAlvo.observacoes
                                    )
                                val restoSemDescanso = secAlvo?.observacoes
                                    ?: SubstituicaoExercicio.restoSemDescanso(exAlvo.observacoes)
                                val instrucoesProfessor =
                                    SubstituicaoExercicio.instrucoesDoProfessor(restoSemDescanso)
                                val obsAlunoInicial =
                                    SubstituicaoExercicio.obsDoAluno(restoSemDescanso)

                                var cargaNova by remember(exAlvo, editandoSecundarioCarga, editandoTerciarioCarga) {
                                    mutableStateOf(
                                        Regex("[0-9]+([.,][0-9]+)?")
                                            .find(secAlvo?.carga ?: exAlvo.carga)?.value.orEmpty()
                                    )
                                }
                                var obsAlunoNova by remember(exAlvo, editandoSecundarioCarga, editandoTerciarioCarga) {
                                    mutableStateOf(
                                        obsAlunoInicial
                                    )
                                }

                                AlertDialog(
                                    onDismissRequest = {
                                        exercicioEditandoCarga = null
                                        editandoSecundarioCarga = false
                                        editandoTerciarioCarga = false
                                    },
                                    title = { Text("Registrar carga e observações") },
                                    text = {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text(
                                                nomeAlvoCarga,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 15.sp
                                            )

                                            if (descansoPrescrito.isNotBlank()) {
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = corCardSecundario,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text(
                                                        text = "⏱ Descanso prescrito: $descansoPrescrito",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = corDestaque,
                                                        modifier = Modifier.padding(10.dp)
                                                    )
                                                }
                                            }

                                            if (instrucoesProfessor.isNotBlank()) {
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = corCardSecundario,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Column(modifier = Modifier.padding(10.dp)) {
                                                        Text(
                                                            text = "Instruções do professor:",
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = corTextoSecundario
                                                        )
                                                        Text(
                                                            text = instrucoesProfessor,
                                                            fontSize = 12.sp,
                                                            color = corTextoPrincipal
                                                        )
                                                    }
                                                }
                                            }

                                            OutlinedTextField(
                                                value = cargaNova,
                                                onValueChange = { digitado ->
                                                    val norm = digitado.replace(".", ",")
                                                    if (norm.matches(Regex("^[0-9]*([,][0-9]{0,2})?$"))) {
                                                        cargaNova = norm
                                                    }
                                                },
                                                label = { Text("Carga utilizada (kg) — ex.: 25 ou 12,5") },
                                                singleLine = true,
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = obsAlunoNova,
                                                onValueChange = { obsAlunoNova = it },
                                                label = { Text("Suas observações (opcional)") },
                                                placeholder = { Text("Ex.: Aumentar carga na próxima semana") },
                                                minLines = 2,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            scope.launch(Dispatchers.IO) {
                                                val numLimpo = cargaNova.trim().trimEnd(',')
                                                val cargaFormatada =
                                                    if (numLimpo.isNotBlank()) "$numLimpo kg" else ""
                                                val textoRecomposto =
                                                    SubstituicaoExercicio.montarObs(
                                                        descansoPrescrito,
                                                        instrucoesProfessor,
                                                        obsAlunoNova
                                                    )
                                                val atualizado = if (secAlvo != null && editandoTerciarioCarga) {
                                                    // 3º exercício do tri-set: grava dentro da tag [TER:...]
                                                    exAlvo.copy(
                                                        observacoes = SubstituicaoExercicio.salvarSecundario(
                                                            exAlvo.observacoes,
                                                            SubstituicaoExercicio.obterSecundario(exAlvo.observacoes),
                                                            secAlvo.copy(
                                                                carga = cargaFormatada,
                                                                observacoes = textoRecomposto
                                                            )
                                                        )
                                                    )
                                                } else if (secAlvo != null) {
                                                    // 2º exercício do bi-set/super-set/tri-set: grava dentro da tag [SEC:...]
                                                    exAlvo.copy(
                                                        observacoes = SubstituicaoExercicio.salvarSecundario(
                                                            exAlvo.observacoes,
                                                            secAlvo.copy(
                                                                carga = cargaFormatada,
                                                                observacoes = textoRecomposto
                                                            )
                                                        )
                                                    )
                                                } else {
                                                    exAlvo.copy(
                                                        carga = cargaFormatada,
                                                        observacoes = SubstituicaoExercicio.combinar(
                                                            textoRecomposto,
                                                            SubstituicaoExercicio.tag(exAlvo.observacoes)
                                                        ).trim()
                                                    )
                                                }
                                                treinoDao.atualizarExercicio(atualizado)
                                                val todosAtualizados = exerciciosDoTreino.map {
                                                    if (it.id == atualizado.id) atualizado else it
                                                }
                                                FirestoreSyncService(db.usuarioDao(), db)
                                                    .atualizarExercicioDoAlunoNoFirestore(
                                                        alunoId = idAluno,
                                                        treino = tr,
                                                        exerciciosAtualizados = todosAtualizados
                                                    )
                                                val alunoAtualHist =
                                                    db.alunoDao().buscarPorIdDireto(idAluno)
                                                val hojeHistStr = SimpleDateFormat(
                                                    "dd/MM/yyyy",
                                                    Locale("pt", "BR")
                                                ).format(Date())
                                                HistoricoCargasAlunoStorage.registrarCarga(
                                                    context = context,
                                                    alunoId = idAluno,
                                                    nomeExercicio = secAlvo?.nome
                                                        ?: atualizado.nome,
                                                    carga = cargaFormatada,
                                                    data = hojeHistStr,
                                                    alunoFirebaseId = alunoAtualHist?.firebaseId
                                                )
                                                withContext(Dispatchers.Main) {
                                                    exercicioEditandoCarga = null
                                                    editandoSecundarioCarga = false
                                                    editandoTerciarioCarga = false
                                                    Toast.makeText(
                                                        context,
                                                        "Carga e observação salvas!",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        }) { Text("Salvar") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = {
                                            exercicioEditandoCarga = null
                                            editandoSecundarioCarga = false
                                            editandoTerciarioCarga = false
                                        }) { Text("Cancelar") }
                                    }
                                )
                            }
                        } else if (treinosAluno.isEmpty()) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = corCartao)
                            ) {
                                Text(
                                    text = "Nenhum treino prescrito disponível no momento.",
                                    modifier = Modifier.padding(16.dp),
                                    color = corTextoSecundario,
                                    fontSize = 13.sp
                                )
                            }
                        } else {
                            val treinosOrdenadosAluno = remember(treinosAluno) {
                                treinosAluno.sortedBy { it.nome.trim().lowercase(Locale.ROOT) }
                            }
                            treinosOrdenadosAluno.forEach { treino ->

                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 10.dp)
                                        .clickable { treinoSelecionadoAlunoId = treino.id },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = corCartao)
                                ) {
                                    Column(modifier = Modifier.padding(14.dp)) {
                                        Text(
                                            text = treino.nome,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 16.sp,
                                            color = corTextoPrincipal
                                        )
                                        Text(
                                            text = "Início: ${treino.dataInicio}" + if (treino.dataFim.isNotBlank()) " • Término: ${treino.dataFim}" else "",
                                            fontSize = 12.sp,
                                            color = corTextoSecundario
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = "Toque para iniciar treino, ver vídeos e registrar cargas ›",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = corDestaque
                                        )
                                    }
                                }
                            }
                        }
                    }

                    "ANAMNESES" -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BotaoVoltarPadrao(onVoltar = { abaAtualAluno = "DASHBOARD" })
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Minhas Anamneses (${anamneses.size})",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = corTextoPrincipal
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        if (anamneses.isEmpty()) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = corCartao)
                            ) {
                                Text(
                                    text = "Nenhuma anamnese registrada no momento.",
                                    modifier = Modifier.padding(16.dp),
                                    color = corTextoSecundario
                                )
                            }
                        } else {
                            anamneses.forEach { anamnese ->
                                val respondida = anamnese.status == "RESPONDIDA"
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 10.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = corCartao)
                                ) {
                                    Column(modifier = Modifier.padding(14.dp)) {
                                        Text(
                                            text = anamnese.nomeModelo,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = corTextoPrincipal
                                        )
                                        Text(
                                            text = if (respondida) {
                                                "Concluída" + if (anamnese.dataResposta.isNotBlank()) " em ${anamnese.dataResposta}" else ""
                                            } else {
                                                "Pendente de preenchimento"
                                            },
                                            color = if (respondida) Color(0xFF2E7D32) else Color(
                                                0xFFB17B00
                                            ),
                                            fontSize = 12.sp
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        OutlinedButton(
                                            onClick = { anamneseSelecionadaId = anamnese.id },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Icon(
                                                Icons.Default.Visibility,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(if (respondida) "VISUALIZAR RESPOSTAS" else "PREENCHER AGORA")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    "PROGRESSO" -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BotaoVoltarPadrao(onVoltar = { abaAtualAluno = "DASHBOARD" })
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Progresso de Cargas",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = corTextoPrincipal
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        SecaoProgressoCargasAluno(
                            treinosAluno = treinosAluno,
                            treinoDao = treinoDao,
                            idAluno = idAluno,
                            corCartao = corCartao,
                            corTextoPrincipal = corTextoPrincipal,
                            corTextoSecundario = corTextoSecundario,
                            corDestaque = corDestaque
                        )
                    }

                    "DOCUMENTOS" -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BotaoVoltarPadrao(onVoltar = { abaAtualAluno = "DASHBOARD" })
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Meus Documentos",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = corTextoPrincipal
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Importe exames, laudos médicos e imagens de evolução para o seu professor.",
                            style = MaterialTheme.typography.bodySmall,
                            color = corTextoSecundario
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        BotaoImportarDocumentoAnamnese(
                            alunoId = idAluno,
                            anamneseRepository = documentoRepository,
                            alunoRepository = alunoRepository,
                            onDocumentoImportado = { mensagemDocumento = "" }
                        )
                        if (mensagemDocumento.isNotBlank()) {
                            Text(
                                text = mensagemDocumento,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        if (documentos.isEmpty()) {
                            Text(
                                text = "Nenhum documento importado ainda.",
                                color = corTextoSecundario,
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else {
                            documentos.forEach { documento ->
                                val ehComparacao = documento.tipoArquivo.startsWith(
                                    "comparacao_",
                                    ignoreCase = true
                                ) ||
                                        documento.nomeArquivo.startsWith(
                                            "comparacao_",
                                            ignoreCase = true
                                        )
                                val nomeExibido = documento.nomeArquivo.removePrefix("comparacao_")
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 5.dp),
                                    colors = CardDefaults.cardColors(containerColor = corCartao)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(
                                                start = 12.dp,
                                                end = 6.dp,
                                                top = 10.dp,
                                                bottom = 10.dp
                                            ),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = nomeExibido,
                                                fontWeight = FontWeight.SemiBold,
                                                color = corTextoPrincipal
                                            )
                                            Text(
                                                text = if (ehComparacao) "Imagem para comparação"
                                                else "Documento médico — ${
                                                    documento.tipoArquivo.uppercase(
                                                        Locale.ROOT
                                                    )
                                                }",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = corTextoSecundario
                                            )
                                            TextButton(
                                                onClick = {
                                                    try {
                                                        abrirDocumentoAnamnese(context, documento)
                                                        mensagemErro = ""
                                                    } catch (erro: Exception) {
                                                        mensagemErro = erro.message
                                                            ?: "Não foi possível abrir o documento."
                                                    }
                                                },
                                                contentPadding = PaddingValues(0.dp)
                                            ) { Text("ABRIR DOCUMENTO") }
                                        }
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    try {
                                                        documentoRepository.excluirDocumento(
                                                            documento.id
                                                        )
                                                        File(documento.caminhoArquivo).delete()
                                                        mensagemErro = ""
                                                    } catch (erro: Exception) {
                                                        mensagemErro = erro.message
                                                            ?: "Não foi possível excluir o documento."
                                                    }
                                                }
                                            }
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Excluir documento",
                                                tint = Color(0xFFD32F2F)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    "PERIODIZACAO" -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BotaoVoltarPadrao(onVoltar = { abaAtualAluno = "DASHBOARD" })
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Periodização do Treino",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = corTextoPrincipal
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        val remoto = dadosPeriodizacaoRemota
                        if (remoto != null) {
                            val macroRemoto = MacrocicloEntity(
                                id = 1L,
                                alunoId = idAluno,
                                nome = remoto["macroNome"] as? String ?: "Planejamento",
                                objetivo = remoto["macroObjetivo"] as? String ?: "",
                                dataInicio = remoto["dataInicio"] as? String ?: "",
                                dataFim = remoto["dataFim"] as? String ?: ""
                            )

                            @Suppress("UNCHECKED_CAST")
                            val fasesRaw =
                                remoto["fases"] as? List<Map<String, Any?>> ?: emptyList()
                            val mesosRemotos = mutableListOf<MesocicloEntity>()
                            val microsRemotos = mutableListOf<MicrocicloEntity>()
                            val sessoesRemotasPorMicro =
                                mutableMapOf<Long, List<SessaoPeriodizacaoEntity>>()
                            var microIdCounter = 1L

                            fasesRaw.forEachIndexed { idxMeso, fMap ->
                                val mesoId = (idxMeso + 1).toLong()
                                mesosRemotos.add(
                                    MesocicloEntity(
                                        id = mesoId,
                                        macrocicloId = 1L,
                                        nome = fMap["nome"] as? String ?: "",
                                        foco = fMap["foco"] as? String ?: "",
                                        dataInicio = fMap["dataInicio"] as? String ?: "",
                                        dataFim = fMap["dataFim"] as? String ?: "",
                                        ordem = idxMeso
                                    )
                                )
                                @Suppress("UNCHECKED_CAST")
                                val microsRaw =
                                    fMap["microciclos"] as? List<Map<String, Any?>> ?: emptyList()
                                microsRaw.forEachIndexed { idxMicro, mMap ->
                                    val mId = microIdCounter++
                                    microsRemotos.add(
                                        MicrocicloEntity(
                                            id = mId,
                                            mesocicloId = mesoId,
                                            nome = mMap["nome"] as? String ?: "",
                                            objetivoSemanal = mMap["objetivoSemanal"] as? String
                                                ?: "",
                                            dataInicio = mMap["dataInicio"] as? String ?: "",
                                            dataFim = mMap["dataFim"] as? String ?: "",
                                            ordem = idxMicro
                                        )
                                    )
                                    @Suppress("UNCHECKED_CAST")
                                    val sessRaw =
                                        mMap["sessoes"] as? List<Map<String, Any?>> ?: emptyList()
                                    sessoesRemotasPorMicro[mId] = sessRaw.mapIndexed { idxS, sMap ->
                                        val trNome = sMap["treinoNome"] as? String ?: ""
                                        val trMatch = treinosAluno.firstOrNull {
                                            it.nome.equals(
                                                trNome,
                                                ignoreCase = true
                                            )
                                        }
                                        SessaoPeriodizacaoEntity(
                                            id = (mId * 100L) + idxS,
                                            microcicloId = mId,
                                            treinoId = trMatch?.id,
                                            diaSemana = sMap["diaSemana"] as? String ?: "SEGUNDA",
                                            titulo = sMap["titulo"] as? String ?: "",
                                            observacoes = sMap["observacoes"] as? String ?: "",
                                            ordem = idxS
                                        )
                                    }
                                }
                            }

                            CalendarioMacrocicloConsolidado(
                                macrociclo = macroRemoto,
                                mesociclos = mesosRemotos,
                                microciclos = microsRemotos,
                                treinosAluno = treinosAluno,
                                modoSomenteLeitura = true,
                                sessoesExternas = sessoesRemotasPorMicro,
                                onVisualizarTreino = { trId ->
                                    treinoSelecionadoAlunoId = trId
                                    abaAtualAluno = "TREINOS"
                                }
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            val coresSemanas = listOf(
                                Color(0xFF2E7D32),
                                Color(0xFF1565C0),
                                Color(0xFFEF6C00),
                                Color(0xFF6A1B9A),
                                Color(0xFF00838F),
                                Color(0xFFC62828)
                            )
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = corCartao)
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = "Painel Semanal • ${macroRemoto.nome}",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = corDestaque
                                    )
                                    mesosRemotos.forEach { meso ->
                                        val microsDaFase =
                                            microsRemotos.filter { it.mesocicloId == meso.id }
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(
                                                    corCardSecundario,
                                                    RoundedCornerShape(12.dp)
                                                )
                                                .padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Text(
                                                text = "FASE: ${meso.nome.uppercase()}" + if (meso.foco.isNotBlank()) " • ${meso.foco}" else "",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = corDestaque
                                            )
                                            microsDaFase.forEachIndexed { idxMicro, micro ->
                                                val corBadge =
                                                    coresSemanas[idxMicro % coresSemanas.size]
                                                val sessoesDia =
                                                    sessoesRemotasPorMicro[micro.id].orEmpty()
                                                Surface(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = corCartao
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(10.dp),
                                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .background(
                                                                            corBadge,
                                                                            RoundedCornerShape(6.dp)
                                                                        )
                                                                        .padding(
                                                                            horizontal = 8.dp,
                                                                            vertical = 3.dp
                                                                        )
                                                                ) {
                                                                    Text(
                                                                        text = "SEMANA ${idxMicro + 1}",
                                                                        fontSize = 10.sp,
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = Color.White
                                                                    )
                                                                }
                                                                Spacer(modifier = Modifier.width(8.dp))
                                                                Text(
                                                                    text = micro.nome,
                                                                    fontSize = 13.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = corTextoPrincipal
                                                                )
                                                            }
                                                            Text(
                                                                text = "${sessoesDia.size}x/sem",
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = corDestaque
                                                            )
                                                        }
                                                        if (sessoesDia.isNotEmpty()) {
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.spacedBy(
                                                                    6.dp
                                                                )
                                                            ) {
                                                                sessoesDia.forEach { sess ->
                                                                    val trVinc =
                                                                        treinosAluno.firstOrNull { it.id == sess.treinoId }
                                                                    Surface(
                                                                        modifier = Modifier
                                                                            .weight(1f)
                                                                            .clickable(enabled = trVinc != null) {
                                                                                trVinc?.let {
                                                                                    treinoSelecionadoAlunoId =
                                                                                        it.id
                                                                                    abaAtualAluno =
                                                                                        "TREINOS"
                                                                                }
                                                                            },
                                                                        shape = RoundedCornerShape(8.dp),
                                                                        color = Color(0xFFFFB300).copy(
                                                                            alpha = 0.22f
                                                                        )
                                                                    ) {
                                                                        Column(
                                                                            modifier = Modifier.padding(
                                                                                8.dp
                                                                            ),
                                                                            horizontalAlignment = Alignment.CenterHorizontally
                                                                        ) {
                                                                            Text(
                                                                                text = sess.diaSemana.take(
                                                                                    3
                                                                                ),
                                                                                fontSize = 10.sp,
                                                                                fontWeight = FontWeight.Bold,
                                                                                color = corTextoPrincipal
                                                                            )
                                                                            Text(
                                                                                text = sess.titulo,
                                                                                fontSize = 12.sp,
                                                                                fontWeight = FontWeight.Bold,
                                                                                color = corDestaque
                                                                            )
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        if (micro.objetivoSemanal.isNotBlank()) {
                                                            Text(
                                                                text = "Variáveis: ${micro.objetivoSemanal}",
                                                                fontSize = 11.sp,
                                                                color = corTextoSecundario
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = corCartao)
                            ) {
                                Text(
                                    text = "Nenhuma periodização publicada pelo professor no momento.",
                                    modifier = Modifier.padding(16.dp),
                                    color = corTextoSecundario,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }
            if (mensagemErro.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = mensagemErro,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
    if (mostrarNotificacoesAluno) {
        AlertDialog(
            onDismissRequest = { mostrarNotificacoesAluno = false },
            title = {
                Text(
                    text = "Notificações",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = corTextoPrincipal
                )
            },
            text = {
                if (todasNotificacoesAluno.isEmpty()) {
                    Text(
                        text = "Nenhuma notificação no momento.",
                        fontSize = 13.sp,
                        color = corTextoSecundario
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        todasNotificacoesAluno.forEach { (chave, titulo, subtitulo) ->
                            val jaLida = chave in idsLidasAluno
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        marcarNotifAlunoComoLida(chave)
                                        mostrarNotificacoesAluno = false
                                        if (chave.startsWith("anam_")) {
                                            val idAnam =
                                                chave.removePrefix("anam_").substringBefore("")
                                                    .toLongOrNull()
                                            if (idAnam != null) anamneseSelecionadaId = idAnam
                                        } else if (chave.startsWith("treino") && !bloqueadoPorAnamneseObrigatoria) {
                                            val idTr =
                                                chave.removePrefix("treino_").substringBefore("_")
                                                    .toLongOrNull()
                                            val trAlvo = treinosAluno.firstOrNull { it.id == idTr }
                                            if (trAlvo != null) {
                                                treinoSelecionadoAlunoId = trAlvo.id
                                                abaAtualAluno = "TREINOS"
                                            }
                                        }
                                    },
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (jaLida) corCartao else corDestaque.copy(
                                        alpha = 0.14f
                                    )
                                )
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = titulo + if (!jaLida) " (Nova)" else "",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = corTextoPrincipal
                                    )
                                    Text(
                                        text = subtitulo,
                                        fontSize = 12.sp,
                                        color = corTextoSecundario
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { mostrarNotificacoesAluno = false }) {
                    Text("Fechar", color = corDestaque)
                }
            }
        )
    }
    if (mostrarDialogoAlterarSenhaAluno) {
        DialogoAlterarMinhaSenha(
            usuarioRepository = usuarioRepository,
            obrigatoria = true,
            onDismiss = { mostrarDialogoAlterarSenhaAluno = false }
        )
    }
}

@Composable
private fun CartaoFrequenciaSemanalAluno(
    datasTreinadas: Set<String>,
    corCartao: Color,
    corTextoPrincipal: Color,
    corTextoSecundario: Color,
    corDestaque: Color
) {
    val fmt = remember { SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")) }
    val diasSemana = remember(datasTreinadas) {
        val cal = Calendar.getInstance().apply {
            firstDayOfWeek = Calendar.MONDAY
            set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
        }
        val siglas = listOf("S", "T", "Q", "Q", "S", "S", "D")
        siglas.map { sigla ->
            val dataStr = fmt.format(cal.time)
            val diaMes = cal.get(Calendar.DAY_OF_MONTH).toString()
            val treinou = dataStr in datasTreinadas
            cal.add(Calendar.DAY_OF_YEAR, 1)
            Triple(sigla, diaMes, treinou)
        }
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = corCartao),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Frequência de Treinos",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = corTextoPrincipal
                )
                Text(
                    text = "${diasSemana.count { it.third }} treino(s) na semana",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF36844A)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                diasSemana.forEach { (sigla, diaMes, treinou) ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = sigla,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = corTextoSecundario
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    if (treinou) Color(0xFF36844A)
                                    else corDestaque.copy(alpha = 0.12f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (treinou) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = "Treinado",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Text(
                                    text = diaMes,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = corTextoPrincipal
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CartaoMenuAluno(
    modifier: Modifier = Modifier,
    titulo: String,
    subtitulo: String,
    icone: ImageVector,
    corFundo: Color,
    corDestaque: Color,
    corTextoPrincipal: Color,
    corTextoSecundario: Color,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier
            .height(112.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = corFundo),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(corDestaque.copy(alpha = 0.15f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icone,
                    contentDescription = titulo,
                    tint = corDestaque,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column {
                Text(
                    text = titulo,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = corTextoPrincipal,
                    maxLines = 1
                )
                Text(
                    text = subtitulo,
                    fontSize = 11.sp,
                    color = corTextoSecundario,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun SecaoProgressoCargasAluno(
    treinosAluno: List<TreinoEntity>,
    treinoDao: TreinoDao,
    idAluno: Long,
    corCartao: Color,
    corTextoPrincipal: Color,
    corTextoSecundario: Color,
    corDestaque: Color
) {
    val context = LocalContext.current
    var abaProgresso by remember { mutableStateOf("GRAFICOS") }
    var fichaSelecionadaId by remember(idAluno) { mutableStateOf<Long?>(null) }
    var mostrarSeletorFicha by remember { mutableStateOf(false) }
    var buscaExercicio by remember { mutableStateOf("") }
    val azulGrafico = Color(0xFF2196F3)

    var historicoPermanente by remember(idAluno) {
        mutableStateOf(
            HistoricoCargasAlunoStorage.listarTodosExerciciosComHistorico(
                context,
                idAluno
            )
        )
    }

    LaunchedEffect(idAluno) {
        val dbLocal = FitCareDatabase.getDatabase(context)
        val fbId = withContext(Dispatchers.IO) {
            runCatching { dbLocal.alunoDao().buscarPorIdDireto(idAluno)?.firebaseId }.getOrNull()
        }
        HistoricoCargasAlunoStorage.sincronizarDoFirestore(context, idAluno, fbId)
        historicoPermanente =
            HistoricoCargasAlunoStorage.listarTodosExerciciosComHistorico(context, idAluno)
    }

    val todosExercicios by produceState(
        initialValue = emptyList<Pair<String, ExercicioEntity>>(),
        key1 = treinosAluno
    ) {
        val lista = mutableListOf<Pair<String, ExercicioEntity>>()
        for (tr in treinosAluno) {
            val exs = try {
                treinoDao.listarExerciciosDoAluno(tr.id, idAluno).first()
            } catch (e: Exception) {
                emptyList()
            }
            exs.forEach { lista.add(tr.nome to it) }
        }
        value = lista
    }

    val seriesPorExercicio = remember(todosExercicios, historicoPermanente) {
        val hojeStr = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(Date())
        val mapaSeries =
            linkedMapOf<String, Pair<String, MutableList<Triple<String, String, Float>>>>()

        historicoPermanente.forEach { (nomeEx, registros) ->
            val pontos = registros.mapNotNull { reg ->
                val valorNum = reg.carga
                    .replace(",", ".")
                    .replace(Regex("[^0-9.]"), "")
                    .toFloatOrNull()
                if (reg.data.isNotBlank() && valorNum != null) {
                    Triple(reg.data, reg.carga, valorNum)
                } else null
            }.toMutableList()
            if (pontos.isNotEmpty()) {
                mapaSeries[nomeEx.trim().lowercase(Locale.ROOT)] = nomeEx to pontos
            }
        }

        todosExercicios.forEach { (_, ex) ->
            val chave = ex.nome.trim().lowercase(Locale.ROOT)
            if (chave !in mapaSeries && ex.carga.isNotBlank()) {
                val valAtual = ex.carga
                    .replace(",", ".")
                    .replace(Regex("[^0-9.]"), "")
                    .toFloatOrNull()
                if (valAtual != null) {
                    mapaSeries[chave] =
                        ex.nome to mutableListOf(Triple(hojeStr, ex.carga, valAtual))
                }
            }
        }

        mapaSeries.values.toList()
    }

    val fichaAtual = treinosAluno.firstOrNull { it.id == fichaSelecionadaId }
    // Filtra pelo ID da ficha (e não pelo nome), evitando misturar fichas homônimas ("Treino A").
    val nomesExerciciosFicha = remember(todosExercicios, fichaSelecionadaId) {
        if (fichaSelecionadaId == null) emptySet()
        else {
            todosExercicios
                .filter { (_, ex) -> ex.treinoId == fichaSelecionadaId }
                .map { (_, ex) -> ex.nome.trim().lowercase(Locale.ROOT) }
                .toSet()
        }
    }

    val seriesFiltradas =
        remember(seriesPorExercicio, fichaSelecionadaId, nomesExerciciosFicha, buscaExercicio) {
            val termo = buscaExercicio.trim()
            var base = seriesPorExercicio
            if (fichaSelecionadaId != null && termo.isBlank()) {
                base = base.filter { (nomeEx, _) ->
                    nomeEx.trim().lowercase(Locale.ROOT) in nomesExerciciosFicha
                }
            }
            if (termo.isBlank()) base
            else base.filter { (nomeEx, _) -> nomeEx.contains(termo, ignoreCase = true) }
        }

    var menuFichaAberto by remember { mutableStateOf(false) }

    Text(
        text = "FICHA",
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        color = corTextoSecundario
    )
    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = corCartao,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                if (fichaAtual != null) azulGrafico else corTextoSecundario.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable { menuFichaAberto = true }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FitnessCenter,
                    contentDescription = null,
                    tint = azulGrafico
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (fichaAtual != null) "Ficha selecionada" else "Selecione a ficha",
                        fontSize = 11.sp,
                        color = corTextoSecundario
                    )
                    Text(
                        text = fichaAtual?.nome ?: "Toque para ver a progressão de carga",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = corTextoPrincipal,
                        maxLines = 1
                    )
                }
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    tint = corTextoSecundario
                )
            }
        }
        DropdownMenu(
            expanded = menuFichaAberto,
            onDismissRequest = { menuFichaAberto = false }
        ) {
            DropdownMenuItem(
                text = { Text("Todas as fichas (histórico completo)") },
                onClick = {
                    fichaSelecionadaId = null
                    buscaExercicio = ""
                    menuFichaAberto = false
                }
            )
            if (treinosAluno.isEmpty()) {
                DropdownMenuItem(
                    text = { Text("Nenhuma ficha ativa disponível") },
                    enabled = false,
                    onClick = {}
                )
            }
            treinosAluno.forEach { tr ->
                DropdownMenuItem(
                    text = { Text(tr.nome) },
                    onClick = {
                        fichaSelecionadaId = tr.id
                        buscaExercicio = ""
                        menuFichaAberto = false
                    }
                )
            }
        }
    }

    if (fichaAtual != null) {
        Text(
            text = "Mostrando os exercícios desta ficha. Use a busca para ver exercícios de fichas antigas.",
            fontSize = 11.sp,
            color = corTextoSecundario
        )
    }

    Spacer(modifier = Modifier.height(4.dp))

    OutlinedTextField(
        value = buscaExercicio,
        onValueChange = { buscaExercicio = it },
        placeholder = { Text("Buscar exercício (inclui fichas antigas)") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = if (buscaExercicio.isNotBlank()) {
            {
                IconButton(onClick = { buscaExercicio = "" }) {
                    Icon(Icons.Filled.Close, contentDescription = "Limpar busca")
                }
            }
        } else null,
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    )

    Spacer(modifier = Modifier.height(8.dp))

    // Seletor de Abas: Gráficos | Planilha
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(corCartao)
            .padding(3.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(if (abaProgresso == "GRAFICOS") azulGrafico else Color.Transparent)
                .clickable { abaProgresso = "GRAFICOS" }
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Gráficos",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = if (abaProgresso == "GRAFICOS") Color.White else corTextoPrincipal
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(if (abaProgresso == "PLANILHA") azulGrafico else Color.Transparent)
                .clickable { abaProgresso = "PLANILHA" }
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Planilha",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = if (abaProgresso == "PLANILHA") Color.White else corTextoPrincipal
            )
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    if (seriesFiltradas.isEmpty()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = corCartao),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(
                text = if (fichaAtual != null || buscaExercicio.isNotBlank()) {
                    "Nenhum registro de carga encontrado para este filtro."
                } else {
                    "Atualize as cargas numéricas nos seus exercícios (ex.: 25 kg) para visualizar seus gráficos e planilha de evolução."
                },
                modifier = Modifier.padding(16.dp),
                color = corTextoSecundario,
                fontSize = 13.sp
            )
        }
        return
    }

    if (abaProgresso == "GRAFICOS") {
        seriesFiltradas.forEach { (nomeExercicio, pontos) ->
            val valores = pontos.map { it.third }
            val primeiro = valores.firstOrNull() ?: 0f
            val ultimo = valores.lastOrNull() ?: 0f
            val delta = ultimo - primeiro
            val corDelta = when {
                delta > 0.001f -> Color(0xFF2E9E5B)
                delta < -0.001f -> Color(0xFFD64545)
                else -> corTextoSecundario
            }

            fun fmtKg(v: Float): String =
                if (v % 1f == 0f) v.toInt().toString()
                else String.format(Locale("pt", "BR"), "%.1f", v)

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = corCartao),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = nomeExercicio,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = corTextoPrincipal
                            )
                            Text(
                                text = if (pontos.size == 1) "1 registro" else "${pontos.size} registros",
                                fontSize = 11.sp,
                                color = corTextoSecundario
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${fmtKg(ultimo)} kg",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = azulGrafico
                            )
                            if (pontos.size > 1) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = corDelta.copy(alpha = 0.15f)
                                ) {
                                    Text(
                                        text = (if (delta > 0.001f) "+" else if (delta < -0.001f) "-" else "") +
                                                fmtKg(kotlin.math.abs(delta)) + " kg desde o início",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = corDelta,
                                        modifier = Modifier.padding(
                                            horizontal = 8.dp,
                                            vertical = 3.dp
                                        )
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val larguraTotal = maxOf(maxWidth, 64.dp * pontos.size)
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            Column(modifier = Modifier.width(larguraTotal)) {
                                androidx.compose.foundation.Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(130.dp)
                                ) {
                                    val n = pontos.size
                                    val minV = valores.minOrNull() ?: 0f
                                    val maxV = valores.maxOrNull() ?: 10f
                                    val folga = ((maxV - minV) * 0.25f).coerceAtLeast(maxV * 0.1f)
                                        .coerceAtLeast(1f)
                                    val lo = (minV - folga).coerceAtLeast(0f)
                                    val hi = maxV + folga
                                    val faixa = (hi - lo).coerceAtLeast(1f)
                                    val margemV = 10.dp.toPx()
                                    val alturaUtil = size.height - 2 * margemV
                                    fun xAt(i: Int) = size.width / n * (i + 0.5f)
                                    fun yAt(v: Float) =
                                        margemV + alturaUtil - ((v - lo) / faixa) * alturaUtil

                                    for (i in 0..3) {
                                        val yGrid = margemV + alturaUtil * (i / 3f)
                                        drawLine(
                                            color = Color.Gray.copy(alpha = 0.22f),
                                            start = androidx.compose.ui.geometry.Offset(0f, yGrid),
                                            end = androidx.compose.ui.geometry.Offset(
                                                size.width,
                                                yGrid
                                            ),
                                            strokeWidth = 1.dp.toPx()
                                        )
                                    }
                                    if (n > 1) {
                                        val linha = androidx.compose.ui.graphics.Path()
                                        val area = androidx.compose.ui.graphics.Path()
                                        valores.forEachIndexed { i, v ->
                                            if (i == 0) {
                                                linha.moveTo(xAt(i), yAt(v))
                                                area.moveTo(xAt(i), size.height)
                                                area.lineTo(xAt(i), yAt(v))
                                            } else {
                                                linha.lineTo(xAt(i), yAt(v))
                                                area.lineTo(xAt(i), yAt(v))
                                            }
                                        }
                                        area.lineTo(xAt(n - 1), size.height)
                                        area.close()
                                        drawPath(
                                            path = area,
                                            color = azulGrafico.copy(alpha = 0.12f)
                                        )
                                        drawPath(
                                            path = linha,
                                            color = azulGrafico,
                                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                                width = 3.dp.toPx(),
                                                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                                join = androidx.compose.ui.graphics.StrokeJoin.Round
                                            )
                                        )
                                    }
                                    valores.forEachIndexed { i, v ->
                                        val centro =
                                            androidx.compose.ui.geometry.Offset(xAt(i), yAt(v))
                                        drawCircle(
                                            color = azulGrafico,
                                            radius = 6.dp.toPx(),
                                            center = centro
                                        )
                                        drawCircle(
                                            color = corCartao,
                                            radius = 2.8.dp.toPx(),
                                            center = centro
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    pontos.forEach { (data, cargaTxt, _) ->
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = cargaTxt,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = azulGrafico,
                                                maxLines = 1
                                            )
                                            Text(
                                                text = data,
                                                fontSize = 9.sp,
                                                color = corTextoSecundario,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (pontos.size == 1) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Atualize a carga nos próximos treinos para acompanhar sua evolução aqui.",
                            fontSize = 11.sp,
                            color = corTextoSecundario
                        )
                    }
                }
            }
        }
    } else {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = corCartao)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                seriesFiltradas.forEach { (nomeExercicio, pontos) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = nomeExercicio,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = corTextoPrincipal,
                            modifier = Modifier.width(120.dp)
                        )
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            pontos.forEach { (data, cargaTxt, _) ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = "→ $data",
                                        fontSize = 11.sp,
                                        color = corTextoSecundario
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Box(
                                        modifier = Modifier
                                            .background(azulGrafico, RoundedCornerShape(12.dp))
                                            .padding(horizontal = 12.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = if (cargaTxt.contains(
                                                    "kg",
                                                    ignoreCase = true
                                                )
                                            ) cargaTxt else "${cargaTxt}kg",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = corTextoSecundario.copy(alpha = 0.15f))
                }
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(azulGrafico.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Arraste a planilha para o lado e veja todos os valores.",
                        fontSize = 12.sp,
                        color = azulGrafico,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun CampoRespostaAnamnese(
    pergunta: PerguntaAnamneseAtribuidaEntity,
    valor: String,
    corTextoPrincipal: Color = Color(0xFF002B5C),
    onChange: (String) -> Unit
) {
    val tituloLowerCampo = pergunta.texto.lowercase(Locale.ROOT)
    val tipoEfetivo = when {
        pergunta.tipoResposta == "TEXTO" && (tituloLowerCampo.contains("frequência") || tituloLowerCampo.contains(
            "frequencia"
        )) -> "CHECKBOX"

        pergunta.tipoResposta == "TEXTO" && tituloLowerCampo.contains("disponibilidade") -> "CHECKBOX"
        else -> pergunta.tipoResposta
    }

    val alternativas = remember(pergunta.opcoes, pergunta.texto) {
        val doBanco = try {
            val json = JSONArray(pergunta.opcoes)
            (0 until json.length()).map { json.getString(it) }
        } catch (e: Exception) {
            emptyList()
        }
        when {
            doBanco.isNotEmpty() -> doBanco
            tituloLowerCampo.contains("frequência") || tituloLowerCampo.contains("frequencia") -> listOf(
                "Não pratico atualmente",
                "1 a 2 vezes por semana",
                "3 a 4 vezes por semana",
                "5 ou mais vezes por semana"
            )

            tituloLowerCampo.contains("disponibilidade") -> listOf(
                "Segunda-feira",
                "Terça-feira",
                "Quarta-feira",
                "Quinta-feira",
                "Sexta-feira",
                "Sábado",
                "Domingo"
            )

            else -> emptyList()
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = pergunta.texto,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = corTextoPrincipal
        )
        if (pergunta.obrigatoria) {
            Text(
                text = "Obrigatória",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        when (tipoEfetivo) {
            "TEXTO" -> {
                OutlinedTextField(
                    value = valor,
                    onValueChange = onChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Sua resposta") },
                    minLines = 2
                )
            }

            "NUMERO" -> {
                OutlinedTextField(
                    value = valor,
                    onValueChange = { novo ->
                        if (novo.matches(Regex("^[0-9]*([.,][0-9]*)?$"))) onChange(novo)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Informe um número") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
            }

            "DATA" -> {
                OutlinedTextField(
                    value = valor,
                    onValueChange = onChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Data") },
                    placeholder = { Text("DD/MM/AAAA") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }

            "SIM_NAO" -> {
                Row(modifier = Modifier.selectableGroup()) {
                    listOf("Sim", "Não").forEach { opcao ->
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .selectable(
                                    selected = valor == opcao,
                                    onClick = { onChange(opcao) },
                                    role = Role.RadioButton
                                )
                                .padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = valor == opcao, onClick = null)
                            Text(text = opcao, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            "SIM_NAO_CHECKBOX" -> {
                val respondeuNao = valor == "Não"
                val selecionadas = remember(valor) {
                    if (valor.startsWith("[")) {
                        try {
                            val json = JSONArray(valor)
                            (0 until json.length()).map { json.getString(it) }.toSet()
                        } catch (e: Exception) {
                            emptySet()
                        }
                    } else {
                        emptySet()
                    }
                }
                val respondeuSim = valor == "SIM_ABERTO" || selecionadas.isNotEmpty()
                val itemOutroAtual = selecionadas.firstOrNull {
                    ehOpcaoOutro(it) || it.startsWith("Outro:", ignoreCase = true)
                }
                val outroMarcado = itemOutroAtual != null
                val textoOutroAtual = if (itemOutroAtual != null && itemOutroAtual.startsWith(
                        "Outro:",
                        ignoreCase = true
                    )
                ) {
                    itemOutroAtual.substringAfter(":").trimStart()
                } else {
                    ""
                }
                val itemDetalhesAtual =
                    selecionadas.firstOrNull { it.startsWith("Detalhes:", ignoreCase = true) }
                val textoDetalhesAtual = itemDetalhesAtual?.substringAfter(":")?.trimStart() ?: ""
                fun salvarListaCondicional(novas: Set<String>) {
                    if (novas.isEmpty()) {
                        onChange("SIM_ABERTO")
                    } else {
                        val arr = JSONArray()
                        novas.forEach { arr.put(it) }
                        onChange(arr.toString())
                    }
                }
                Row(modifier = Modifier.selectableGroup()) {
                    listOf("Sim", "Não").forEach { opcao ->
                        val sel = if (opcao == "Sim") respondeuSim else respondeuNao
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .selectable(
                                    selected = sel,
                                    onClick = {
                                        if (opcao == "Não") onChange("Não")
                                        else if (!respondeuSim) onChange("SIM_ABERTO")
                                    },
                                    role = Role.RadioButton
                                )
                                .padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = sel, onClick = null)
                            Text(text = opcao, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (respondeuSim) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Selecione as opções que se aplicam:",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = corTextoPrincipal
                    )
                    alternativas.forEach { opcao ->
                        val ehEstaOutro = ehOpcaoOutro(opcao)
                        val marcada = if (ehEstaOutro) outroMarcado else opcao in selecionadas
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val novas = selecionadas.toMutableSet()
                                    if (ehEstaOutro) {
                                        if (outroMarcado) {
                                            novas.removeAll {
                                                ehOpcaoOutro(it) || it.startsWith(
                                                    "Outro:",
                                                    ignoreCase = true
                                                )
                                            }
                                        } else {
                                            novas.add("Outro:")
                                        }
                                    } else {
                                        if (opcao in novas) novas.remove(opcao) else novas.add(opcao)
                                    }
                                    salvarListaCondicional(novas)
                                }
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = marcada,
                                onCheckedChange = { checked ->
                                    val novas = selecionadas.toMutableSet()
                                    if (ehEstaOutro) {
                                        if (checked) {
                                            if (!outroMarcado) novas.add("Outro:")
                                        } else {
                                            novas.removeAll {
                                                ehOpcaoOutro(it) || it.startsWith(
                                                    "Outro:",
                                                    ignoreCase = true
                                                )
                                            }
                                        }
                                    } else {
                                        if (checked) novas.add(opcao) else novas.remove(opcao)
                                    }
                                    salvarListaCondicional(novas)
                                }
                            )
                            Text(text = opcao, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (outroMarcado) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = textoOutroAtual,
                            onValueChange = { digitado ->
                                val novas = selecionadas.filterNot {
                                    ehOpcaoOutro(it) || it.startsWith("Outro:", ignoreCase = true)
                                }.toMutableSet()
                                novas.add("Outro: $digitado")
                                salvarListaCondicional(novas)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Descreva qual outro") },
                            minLines = 2
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = textoDetalhesAtual,
                        onValueChange = { digitado ->
                            val novas = selecionadas.filterNot {
                                it.startsWith("Detalhes:", ignoreCase = true)
                            }.toMutableSet()
                            if (digitado.isNotBlank()) {
                                novas.add("Detalhes: $digitado")
                            }
                            salvarListaCondicional(novas)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Descreva detalhes adicionais (opcional)") },
                        minLines = 2
                    )
                }
            }

            "MULTIPLA_ESCOLHA" -> {
                val outroSelecionado =
                    ehOpcaoOutro(valor) || valor.startsWith("Outro:", ignoreCase = true)
                val textoOutroAtual = if (valor.startsWith("Outro:", ignoreCase = true)) {
                    valor.substringAfter(":").trimStart()
                } else {
                    ""
                }
                Column(modifier = Modifier.selectableGroup()) {
                    alternativas.forEach { opcao ->
                        val ehEstaOutro = ehOpcaoOutro(opcao)
                        val selecionada = if (ehEstaOutro) outroSelecionado else valor == opcao
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selecionada,
                                    onClick = {
                                        if (ehEstaOutro) {
                                            if (!outroSelecionado) onChange("Outro:")
                                        } else {
                                            onChange(opcao)
                                        }
                                    },
                                    role = Role.RadioButton
                                )
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = selecionada, onClick = null)
                            Text(text = opcao, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (outroSelecionado) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = textoOutroAtual,
                            onValueChange = { digitado -> onChange("Outro: $digitado") },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Descreva qual") },
                            minLines = 2
                        )
                    }
                }
            }

            "CHECKBOX" -> {
                val selecionadas = remember(valor) {
                    try {
                        val json = JSONArray(valor)
                        (0 until json.length()).map { json.getString(it) }.toSet()
                    } catch (e: Exception) {
                        emptySet()
                    }
                }
                val itemOutroAtual = selecionadas.firstOrNull {
                    ehOpcaoOutro(it) || it.startsWith("Outro:", ignoreCase = true)
                }
                val outroMarcado = itemOutroAtual != null
                val textoOutroAtual = if (itemOutroAtual != null && itemOutroAtual.startsWith(
                        "Outro:",
                        ignoreCase = true
                    )
                ) {
                    itemOutroAtual.substringAfter(":").trimStart()
                } else {
                    ""
                }

                fun salvarConjunto(novas: Set<String>) {
                    if (novas.isEmpty()) {
                        onChange("")
                    } else {
                        val json = JSONArray()
                        novas.forEach { item -> json.put(item) }
                        onChange(json.toString())
                    }
                }

                alternativas.forEach { opcao ->
                    val ehEstaOutro = ehOpcaoOutro(opcao)
                    val marcada = if (ehEstaOutro) outroMarcado else opcao in selecionadas
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val novas = selecionadas.toMutableSet()
                                if (ehEstaOutro) {
                                    if (outroMarcado) {
                                        novas.removeAll {
                                            ehOpcaoOutro(it) || it.startsWith(
                                                "Outro:",
                                                ignoreCase = true
                                            )
                                        }
                                    } else {
                                        novas.add("Outro:")
                                    }
                                } else {
                                    if (opcao in novas) novas.remove(opcao) else novas.add(opcao)
                                }
                                salvarConjunto(novas)
                            }
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = marcada,
                            onCheckedChange = { checked ->
                                val novas = selecionadas.toMutableSet()
                                if (ehEstaOutro) {
                                    if (checked) {
                                        if (!outroMarcado) novas.add("Outro:")
                                    } else {
                                        novas.removeAll {
                                            ehOpcaoOutro(it) || it.startsWith(
                                                "Outro:",
                                                ignoreCase = true
                                            )
                                        }
                                    }
                                } else {
                                    if (checked) novas.add(opcao) else novas.remove(opcao)
                                }
                                salvarConjunto(novas)
                            }
                        )
                        Text(text = opcao, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (outroMarcado) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = textoOutroAtual,
                        onValueChange = { digitado ->
                            val novas = selecionadas.filterNot {
                                ehOpcaoOutro(it) || it.startsWith("Outro:", ignoreCase = true)
                            }.toMutableSet()
                            novas.add("Outro: $digitado")
                            salvarConjunto(novas)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Descreva qual") },
                        minLines = 2
                    )
                }
            }

            "SIM_NAO_TEXTO" -> {
                val respondeuNao = valor == "Não"
                val respondeuSim = valor == "Sim" || valor.startsWith("Sim:", ignoreCase = true)
                val detalheSim = if (valor.startsWith("Sim:", ignoreCase = true)) {
                    valor.substringAfter(":").trimStart()
                } else ""

                val rotuloDetalhe = when {
                    tituloLowerCampo.contains("lesão") ||
                            tituloLowerCampo.contains("lesao") ||
                            tituloLowerCampo.contains("limitação") ||
                            tituloLowerCampo.contains("limitacao") ->
                        "Descreva qual(is) lesão(ões) ou limitação(ões)"

                    tituloLowerCampo.contains("medicamento") ->
                        "Descreva qual(is) medicamento(s)"

                    else -> "Descreva os detalhes"
                } + if (pergunta.obrigatoria) " *" else ""

                Row(modifier = Modifier.selectableGroup()) {
                    listOf("Sim", "Não").forEach { opcao ->
                        val sel = if (opcao == "Sim") respondeuSim else respondeuNao
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .selectable(
                                    selected = sel,
                                    onClick = { onChange(if (opcao == "Não") "Não" else "Sim:") },
                                    role = Role.RadioButton
                                )
                                .padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = sel, onClick = null)
                            Text(text = opcao, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (respondeuSim) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = detalheSim,
                        onValueChange = { digitado -> onChange("Sim: $digitado") },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(rotuloDetalhe) },
                        minLines = 2
                    )
                }
            }

            else -> {
                OutlinedTextField(
                    value = valor,
                    onValueChange = onChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Sua resposta") }
                )
            }
        }
    }
}


@Composable
private fun DialogoTimerDescanso(
    titulo: String,
    segundosIniciais: Int,
    onFechar: () -> Unit
) {
    val context = LocalContext.current
    var restantes by remember(segundosIniciais) { mutableIntStateOf(segundosIniciais) }
    var vibrado by remember { mutableStateOf(false) }
    LaunchedEffect(segundosIniciais) {
        while (true) {
            delay(1000L)
            restantes -= 1
            if (restantes <= 0 && !vibrado) {
                vibrado = true
                runCatching {
                    val vibrator =
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            val mgr =
                                context.getSystemService(android.os.VibratorManager::class.java)
                            mgr?.defaultVibrator
                        } else {
                            @Suppress("DEPRECATION")
                            context.getSystemService(android.content.Context.VIBRATOR_SERVICE) as? android.os.Vibrator
                        }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        vibrator?.vibrate(
                            android.os.VibrationEffect.createOneShot(
                                600,
                                android.os.VibrationEffect.DEFAULT_AMPLITUDE
                            )
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator?.vibrate(600)
                    }
                }
            }
        }
    }
    val estourado = restantes < 0
    val absoluto = kotlin.math.abs(restantes)
    val mins = absoluto / 60
    val segs = absoluto % 60
    val texto = String.format(
        Locale.ROOT,
        if (estourado) "-%02d:%02d" else "%02d:%02d",
        mins,
        segs
    )
    androidx.compose.ui.window.Dialog(onDismissRequest = onFechar) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (estourado) Color(0xFF3B0A0A) else Color(0xFF0F1722),
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = onFechar) {
                        Text(
                            "✕",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text(
                    titulo,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = texto,
                    color = if (estourado || restantes == 0) Color(0xFFFF5252) else Color.White,
                    fontSize = 48.sp,
                    fontWeight = FontWeight.Bold
                )
                if (estourado || restantes == 0) {
                    Text(
                        text = if (estourado) "Descanso ultrapassado" else "Descanso concluído",
                        color = Color(0xFFFF8A80),
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

private data class ItemExecucaoSeries(
    val chave: String,
    val nome: String,
    val series: Int,
    val repeticoes: String,
    val carga: String,
    val rotulo: String?
)

@Composable
private fun DialogoExecucaoSeriesExercicio(
    exercicio: ExercicioEntity,
    secundario: DadosExercicioSecundario?,
    terciario: DadosExercicioSecundario? = null,
    seriesFeitas: androidx.compose.runtime.snapshots.SnapshotStateMap<String, Boolean>,
    onConcluirExercicio: () -> Unit,
    corCartao: Color,
    corTextoPrincipal: Color,
    corTextoSecundario: Color,
    corDestaque: Color,
    onIniciarTimer: (String, Int) -> Unit,
    onFechar: () -> Unit
) {
    val descansoPrescrito = descansoPrescritoSegundos(exercicio.observacoes)
    val segsDescanso = descansoPrescrito ?: DESCANSO_PADRAO_SEGUNDOS
    val textoDescanso =
        String.format(Locale.ROOT, "%02d:%02d", segsDescanso / 60, segsDescanso % 60)

    // Exercício principal + (se houver) o conjugado do bi-set / super-set
    val itens = remember(exercicio.id, exercicio.observacoes, terciario) {
        buildList {
            add(
                ItemExecucaoSeries(
                    chave = "A",
                    nome = exercicio.nome,
                    series = parsearNumeroSeries(exercicio.series),
                    repeticoes = exercicio.repeticoes,
                    carga = exercicio.carga,
                    rotulo = null
                )
            )
            if (secundario != null && secundario.nome.isNotBlank()) {
                add(
                    ItemExecucaoSeries(
                        chave = "B",
                        nome = secundario.nome,
                        series = parsearNumeroSeries(secundario.series),
                        repeticoes = secundario.repeticoes,
                        carga = secundario.carga,
                        rotulo = when (secundario.tipo) {
                            "BISET" -> "Bi-set"
                            "TRISET" -> "Tri-set"
                            else -> "Super-set"
                        }
                    )
                )
            }
            if (secundario != null && secundario.tipo == "TRISET" &&
                terciario != null && terciario.nome.isNotBlank()
            ) {
                add(
                    ItemExecucaoSeries(
                        chave = "C",
                        nome = terciario.nome,
                        series = parsearNumeroSeries(terciario.series),
                        repeticoes = terciario.repeticoes,
                        carga = terciario.carga,
                        rotulo = "Tri-set"
                    )
                )
            }
        }
    }

    fun chaveSerie(item: ItemExecucaoSeries, n: Int) = "${exercicio.id}:${item.chave}:$n"
    val totalSeries = itens.sumOf { it.series }
    val feitas = itens.sumOf { item ->
        (1..item.series).count { n -> seriesFeitas[chaveSerie(item, n)] == true }
    }
    val todasFeitas = totalSeries > 0 && feitas >= totalSeries

    androidx.compose.ui.window.Dialog(onDismissRequest = onFechar) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = corCartao,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Executar séries",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = corTextoPrincipal,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onFechar) {
                        Text("✕", fontWeight = FontWeight.Bold, color = corTextoSecundario)
                    }
                }
                Text(
                    text = if (descansoPrescrito != null) "⏱ Descanso prescrito: $textoDescanso"
                    else "⏱ Descanso padrão: $textoDescanso (o professor não definiu)",
                    fontSize = 12.sp,
                    color = corDestaque,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "$feitas de $totalSeries séries concluídas",
                    fontSize = 12.sp,
                    color = corTextoSecundario
                )
                Spacer(modifier = Modifier.height(8.dp))

                if (itens.size > 1) {
                    // BI-SET / SUPER-SET / TRI-SET: cada série é uma rodada. Faz a série do 1º exercício e,
                    // sem pausa, a do 2º (e do 3º no tri-set); só então descansa (um único timer) e começa a próxima rodada.
                    val rodadas = itens.maxOf { it.series }
                    Text(
                        text = (itens.getOrNull(1)?.rotulo ?: "Bi-set") +
                                ": faça os exercícios em sequência, sem pausa, e descanse só no fim da série.",
                        fontSize = 12.sp,
                        color = corTextoSecundario
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    repeat(rodadas) { idx ->
                        val n = idx + 1
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = corTextoSecundario.copy(alpha = 0.08f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "Série $n",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = corTextoPrincipal
                                )
                                itens.filter { n <= it.series }.forEach { item ->
                                    val chave = chaveSerie(item, n)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = seriesFeitas[chave] == true,
                                            onCheckedChange = { seriesFeitas[chave] = it }
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.nome,
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 13.sp,
                                                color = corTextoPrincipal
                                            )
                                            Text(
                                                text = "${item.repeticoes} • Carga: ${item.carga.ifBlank { "-" }}",
                                                fontSize = 11.sp,
                                                color = corTextoSecundario
                                            )
                                        }
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        onIniciarTimer(
                                            "Descanso • ${itens[0].rotulo ?: itens.getOrNull(1)?.rotulo ?: "Bi-set"} • Série $n",
                                            segsDescanso
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(
                                        horizontal = 12.dp,
                                        vertical = 4.dp
                                    )
                                ) {
                                    Text("⏱ Descansar $textoDescanso", fontSize = 13.sp)
                                }
                            }
                        }
                    }
                } else itens.forEach { item ->
                    Spacer(modifier = Modifier.height(6.dp))
                    if (item.rotulo != null) {
                        Text(
                            text = item.rotulo.uppercase(Locale.ROOT),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                            color = corDestaque
                        )
                    }
                    Text(
                        text = item.nome,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = corTextoPrincipal
                    )
                    Text(
                        text = "${item.series} séries • ${item.repeticoes} • Carga: ${item.carga.ifBlank { "-" }}",
                        fontSize = 12.sp,
                        color = corTextoSecundario
                    )
                    repeat(item.series) { idx ->
                        val n = idx + 1
                        val chave = chaveSerie(item, n)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Checkbox(
                                checked = seriesFeitas[chave] == true,
                                onCheckedChange = { seriesFeitas[chave] = it }
                            )
                            Text(
                                text = "Série $n",
                                modifier = Modifier.weight(1f),
                                color = corTextoPrincipal,
                                fontWeight = FontWeight.Medium
                            )
                            OutlinedButton(
                                onClick = {
                                    onIniciarTimer(
                                        "Descanso • ${item.nome} • Série $n",
                                        segsDescanso
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text("⏱ $textoDescanso", fontSize = 13.sp)
                            }
                        }
                        HorizontalDivider(color = corTextoSecundario.copy(alpha = 0.2f))
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = {
                        onConcluirExercicio()
                        onFechar()
                    },
                    enabled = todasFeitas,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Concluir exercício", fontWeight = FontWeight.Bold)
                }
                if (!todasFeitas) {
                    Text(
                        text = "Marque todas as séries para concluir o exercício.",
                        fontSize = 11.sp,
                        color = corTextoSecundario,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                TextButton(onClick = onFechar, modifier = Modifier.fillMaxWidth()) {
                    Text("Fechar")
                }
            }
        }
    }
}

@Composable
private fun DialogoResumoConclusaoTreino(
    nomeTreino: String,
    duracaoSegundos: Long,
    progressaoCarga: List<String>,
    corCartao: Color,
    corTextoPrincipal: Color,
    corTextoSecundario: Color,
    onRegistrarDor: () -> Unit,
    onFecharSemFinalizar: () -> Unit,
    onConcluir: () -> Unit
) {
    val mins = duracaoSegundos / 60
    val segs = duracaoSegundos % 60
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { /* Bloqueado ao tocar fora: use o botão X ou Concluir */ },
        properties = androidx.compose.ui.window.DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = corCartao,
            tonalElevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = "Você finalizou seu treino, parabéns!",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = corTextoPrincipal,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onFecharSemFinalizar,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Text(
                            text = "✕",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = corTextoSecundario
                        )
                    }
                }
                Text(
                    text = nomeTreino,
                    fontSize = 14.sp,
                    color = corTextoSecundario
                )
                Text(
                    text = "Duração total: ${String.format(Locale.ROOT, "%02d:%02d", mins, segs)}",
                    fontWeight = FontWeight.SemiBold,
                    color = corTextoPrincipal
                )
                if (progressaoCarga.isNotEmpty()) {
                    Text(
                        text = "Progressão de carga",
                        fontWeight = FontWeight.Bold,
                        color = corTextoPrincipal
                    )
                    progressaoCarga.forEach {
                        Text("• $it", fontSize = 13.sp, color = Color(0xFF4CAF50))
                    }
                }
                Text(
                    text = "Sentiu dor ou desconforto? Você pode registrar agora.",
                    fontSize = 12.sp,
                    color = corTextoSecundario
                )
                OutlinedButton(
                    onClick = onRegistrarDor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Registrar dor / desconforto")
                }
                Button(
                    onClick = onConcluir,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Concluir", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
