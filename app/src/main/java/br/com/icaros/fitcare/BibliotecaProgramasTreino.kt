package br.com.icaros.fitcare

import androidx.compose.material.icons.filled.MenuBook
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.sync.Mutex
import br.com.icaros.fitcare.data.RelogioServidor
import kotlinx.coroutines.sync.withLock
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.awaitFirstDown
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.gestures.awaitEachGesture
import android.app.DatePickerDialog
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import br.com.icaros.fitcare.data.AlunoEntity
import br.com.icaros.fitcare.data.AlunoRepository
import br.com.icaros.fitcare.data.ExercicioEntity
import br.com.icaros.fitcare.data.FitCareDatabase
import br.com.icaros.fitcare.data.FirestoreSyncService
import br.com.icaros.fitcare.data.TreinoEntity
import br.com.icaros.fitcare.data.TreinoRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState

data class ExercicioFichaModel(
    val nome: String = "",
    val series: String = "3",
    val repeticoes: String = "12",
    val carga: String = "",
    val descanso: String = "01:00",
    val observacoes: String = "",
    val videoTipo: String = "",
    val videoUrl: String = "",
    val videoNome: String = ""
)

data class FichaTreinoModel(
    val id: String = java.util.UUID.randomUUID().toString(),
    val letra: String = "A",
    val nome: String = "Treino A",
    val descricao: String = "",
    val observacoes: String = "",
    val exercicios: List<ExercicioFichaModel> = listOf(ExercicioFichaModel())
)

data class ProgramaTreinoBiblioteca(
    val id: String = java.util.UUID.randomUUID().toString(),
    val pasta: String = "Geral",
    val nome: String,
    val objetivo: String = "",
    val fichas: List<FichaTreinoModel> = listOf(FichaTreinoModel()),
    /** Carimbo da última edição local/remota (ms). Usado para resolver conflitos na sincronização. */
    val atualizadoEm: Long = 0L
)

object BibliotecaProgramasStorage {
    private const val PREFS = "fitcare_biblioteca_programas"
    private const val CHAVE = "programas_json"
    private const val CHAVE_EXCLUIDOS = "programas_excluidos_json"
    private val mutexSyncBiblioteca = Mutex()

    fun listarTodos(context: Context): List<ProgramaTreinoBiblioteca> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(CHAVE, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val fichasArr = obj.optJSONArray("fichas") ?: JSONArray()
                val fichas = (0 until fichasArr.length()).mapNotNull { j ->
                    val fObj = fichasArr.optJSONObject(j) ?: return@mapNotNull null
                    val exArr = fObj.optJSONArray("exercicios") ?: JSONArray()
                    val exs = (0 until exArr.length()).mapNotNull { k ->
                        val eObj = exArr.optJSONObject(k) ?: return@mapNotNull null
                        ExercicioFichaModel(
                            nome = eObj.optString("nome"),
                            series = eObj.optString("series", "3"),
                            repeticoes = eObj.optString("repeticoes", "12"),
                            carga = eObj.optString("carga"),
                            descanso = eObj.optString("descanso", "01:00"),
                            observacoes = eObj.optString("observacoes"),
                            videoTipo = eObj.optString("videoTipo"),
                            videoUrl = eObj.optString("videoUrl"),
                            videoNome = eObj.optString("videoNome")
                        )
                    }
                    FichaTreinoModel(
                        id = fObj.optString("id", java.util.UUID.randomUUID().toString()),
                        letra = fObj.optString("letra", "A"),
                        nome = fObj.optString("nome", "Treino A"),
                        descricao = fObj.optString("descricao"),
                        observacoes = fObj.optString("observacoes"),
                        exercicios = exs.ifEmpty { listOf(ExercicioFichaModel()) }
                    )
                }
                ProgramaTreinoBiblioteca(
                    id = obj.optString("id", java.util.UUID.randomUUID().toString()),
                    pasta = obj.optString("pasta", "Geral").ifBlank { "Geral" },
                    nome = obj.optString("nome"),
                    objetivo = obj.optString("objetivo"),
                    fichas = fichas.ifEmpty { listOf(FichaTreinoModel()) },
                    atualizadoEm = obj.optLong("atualizadoEm", 0L)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun atualizarFichaBibliotecaDeTreinoDoAluno(
        context: Context,
        observacoesTreino: String,
        nomeTreino: String,
        descricaoTreino: String,
        exerciciosAtualizados: List<ExercicioFichaModel>
    ) {
        val progId = SubstituicaoExercicio.extrairProgramaBibliotecaId(observacoesTreino) ?: return
        val lista = listarTodos(context).toMutableList()
        val idxProg = lista.indexOfFirst { it.id == progId }
        if (idxProg < 0) return
        val prog = lista[idxProg]
        val nomeBaseFicha = nomeTreino.substringBefore(" • ").trim()
        val idxFicha = prog.fichas.indexOfFirst { f ->
            f.nome.trim().equals(nomeBaseFicha, ignoreCase = true) ||
                    nomeTreino.trim().startsWith(f.nome.trim(), ignoreCase = true)
        }.takeIf { it >= 0 } ?: 0

        val novasFichas = prog.fichas.toMutableList()
        if (idxFicha in novasFichas.indices) {
            novasFichas[idxFicha] = novasFichas[idxFicha].copy(
                nome = nomeBaseFicha.ifBlank { novasFichas[idxFicha].nome },
                descricao = descricaoTreino.trim(),
                exercicios = exerciciosAtualizados.ifEmpty { novasFichas[idxFicha].exercicios }
            )
            lista[idxProg] = prog.copy(
                fichas = novasFichas,
                atualizadoEm = RelogioServidor.agora(context)
            )
            persistir(context, lista)
            dispararSyncBibliotecaBackground(context)
        }
    }

    fun salvarPrograma(context: Context, programa: ProgramaTreinoBiblioteca) {
        val carimbado = programa.copy(atualizadoEm = RelogioServidor.agora(context))
        val lista = listarTodos(context).toMutableList()
        val idx = lista.indexOfFirst { it.id == carimbado.id }
        if (idx >= 0) lista[idx] = carimbado else lista.add(0, carimbado)
        persistir(context, lista)
        // Se o programa tinha sido excluído antes, a nova gravação cancela a exclusão.
        val excluidos = lerExcluidos(context)
        if (excluidos.remove(carimbado.id) != null) salvarExcluidos(context, excluidos)
        dispararSyncBibliotecaBackground(context)
    }

    fun duplicarPrograma(
        context: Context,
        programa: ProgramaTreinoBiblioteca,
        novaPasta: String? = null
    ): ProgramaTreinoBiblioteca {
        val copia = programa.copy(
            id = java.util.UUID.randomUUID().toString(),
            pasta = novaPasta?.takeIf { it.isNotBlank() } ?: programa.pasta,
            nome = "${programa.nome} (Cópia)",
            fichas = programa.fichas.map { f ->
                f.copy(id = java.util.UUID.randomUUID().toString())
            }
        )
        salvarPrograma(context, copia)
        return copia
    }

    fun excluirPrograma(context: Context, id: String) {
        val lista = listarTodos(context).filterNot { it.id == id }
        persistir(context, lista)
        // Marca a exclusão (tombstone) para que ela chegue ao Firestore e aos outros aparelhos.
        val excluidos = lerExcluidos(context)
        excluidos[id] = RelogioServidor.agora(context)
        salvarExcluidos(context, excluidos)
        dispararSyncBibliotecaBackground(context)
    }

    private fun lerExcluidos(context: Context): MutableMap<String, Long> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(CHAVE_EXCLUIDOS, "{}") ?: "{}"
        val mapa = linkedMapOf<String, Long>()
        runCatching {
            val obj = JSONObject(raw)
            obj.keys().forEach { k -> mapa[k] = obj.optLong(k, 0L) }
        }
        return mapa
    }

    private fun salvarExcluidos(context: Context, mapa: Map<String, Long>) {
        val obj = JSONObject()
        mapa.forEach { (k, v) -> obj.put(k, v) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(CHAVE_EXCLUIDOS, obj.toString()).apply()
    }

    private fun dispararSyncBibliotecaBackground(context: Context) {
        val appCtx = context.applicationContext
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            runCatching { sincronizarBibliotecaComFirestore(appCtx) }
        }
    }

    private fun persistir(context: Context, lista: List<ProgramaTreinoBiblioteca>) {
        val arr = JSONArray()
        lista.forEach { prog ->
            val fichasArr = JSONArray()
            prog.fichas.forEach { f ->
                val exArr = JSONArray()
                f.exercicios.forEach { e ->
                    exArr.put(JSONObject().apply {
                        put("nome", e.nome)
                        put("series", e.series)
                        put("repeticoes", e.repeticoes)
                        put("carga", e.carga)
                        put("descanso", e.descanso)
                        put("observacoes", e.observacoes)
                        put("videoTipo", e.videoTipo)
                        put("videoUrl", e.videoUrl)
                        put("videoNome", e.videoNome)
                    })
                }
                fichasArr.put(JSONObject().apply {
                    put("id", f.id)
                    put("letra", f.letra)
                    put("nome", f.nome)
                    put("descricao", f.descricao)
                    put("observacoes", f.observacoes)
                    put("exercicios", exArr)
                })
            }
            arr.put(JSONObject().apply {
                put("id", prog.id)
                put("pasta", prog.pasta)
                put("nome", prog.nome)
                put("objetivo", prog.objetivo)
                put("atualizadoEm", prog.atualizadoEm)
                put("fichas", fichasArr)
            })
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(CHAVE, arr.toString())
            .apply()
    }

    fun calcularAssinaturaPrograma(programa: ProgramaTreinoBiblioteca): String {
        val sb = StringBuilder()
        sb.append(programa.nome.trim()).append("|").append(programa.objetivo.trim()).append(";")
        programa.fichas.forEach { f ->
            sb.append(f.letra).append("|").append(f.nome.trim()).append("|")
                .append(f.descricao.trim()).append("|").append(f.observacoes.trim()).append(":")
            f.exercicios.filter { it.nome.isNotBlank() }.forEach { e ->
                sb.append(e.nome.trim()).append(",").append(e.series.trim()).append(",")
                    .append(e.repeticoes.trim()).append(",").append(e.carga.trim()).append(",")
                    .append(e.descanso.trim()).append(",").append(e.observacoes.trim()).append(",")
                    .append(e.videoUrl.trim()).append(";")
            }
        }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(sb.toString().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    private fun programaParaPayload(prog: ProgramaTreinoBiblioteca, ts: Long): String =
        JSONObject().apply {
            put("id", prog.id)
            put("pasta", prog.pasta)
            put("nome", prog.nome)
            put("objetivo", prog.objetivo)
            put("assinatura", calcularAssinaturaPrograma(prog))
            put("atualizadoEm", ts)
            val fArr = JSONArray()
            prog.fichas.forEach { f ->
                val eArr = JSONArray()
                f.exercicios.forEach { e ->
                    eArr.put(JSONObject().apply {
                        put("nome", e.nome)
                        put("series", e.series)
                        put("repeticoes", e.repeticoes)
                        put("carga", e.carga)
                        put("descanso", e.descanso)
                        put("observacoes", e.observacoes)
                        put("videoTipo", e.videoTipo)
                        put("videoUrl", e.videoUrl)
                        put("videoNome", e.videoNome)
                    })
                }
                fArr.put(JSONObject().apply {
                    put("id", f.id)
                    put("letra", f.letra)
                    put("nome", f.nome)
                    put("descricao", f.descricao)
                    put("observacoes", f.observacoes)
                    put("exercicios", eArr)
                })
            }
            put("fichas", fArr)
        }.toString()

    private fun programaDePayload(id: String, payload: String, ts: Long): ProgramaTreinoBiblioteca {
        val obj = JSONObject(payload)
        val fArr = obj.optJSONArray("fichas") ?: JSONArray()
        val fichas = (0 until fArr.length()).mapNotNull { j ->
            val fObj = fArr.optJSONObject(j) ?: return@mapNotNull null
            val eArr = fObj.optJSONArray("exercicios") ?: JSONArray()
            val exs = (0 until eArr.length()).mapNotNull { k ->
                val eObj = eArr.optJSONObject(k) ?: return@mapNotNull null
                ExercicioFichaModel(
                    nome = eObj.optString("nome"),
                    series = eObj.optString("series", "3"),
                    repeticoes = eObj.optString("repeticoes", "12"),
                    carga = eObj.optString("carga"),
                    descanso = eObj.optString("descanso", "01:00"),
                    observacoes = eObj.optString("observacoes"),
                    videoTipo = eObj.optString("videoTipo"),
                    videoUrl = eObj.optString("videoUrl"),
                    videoNome = eObj.optString("videoNome")
                )
            }
            FichaTreinoModel(
                id = fObj.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                letra = fObj.optString("letra", "A"),
                nome = fObj.optString("nome", "Treino A"),
                descricao = fObj.optString("descricao"),
                observacoes = fObj.optString("observacoes"),
                exercicios = exs.ifEmpty { listOf(ExercicioFichaModel()) }
            )
        }
        return ProgramaTreinoBiblioteca(
            id = id,
            pasta = obj.optString("pasta", "Geral").ifBlank { "Geral" },
            nome = obj.optString("nome"),
            objetivo = obj.optString("objetivo"),
            fichas = fichas.ifEmpty { listOf(FichaTreinoModel()) },
            atualizadoEm = ts
        )
    }

    /**
     * Sincroniza a Biblioteca de Programas com o Firestore resolvendo conflitos por programa:
     *  - vence a versão com maior `atualizadoEm` (edição mais recente);
     *  - exclusões são propagadas por "tombstone" (campo `excluido`), em vez de reaparecerem;
     *  - nunca sobrescreve o remoto com uma versão local mais antiga;
     *  - só grava no armazenamento local o que o sync alterou (não pisa em edição feita durante o sync).
     * Retorna true somente se a sincronização terminou sem erro.
     */
    suspend fun sincronizarBibliotecaComFirestore(context: Context): Boolean =
        mutexSyncBiblioteca.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
                        ?: return@withContext false
                    val col = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                        .collection("usuarios").document(uid).collection("biblioteca_programas")

                    // Corrige o relógio pelo servidor antes de comparar carimbos.
                    RelogioServidor.sincronizar(context)
                    val remotos = col.get().await().documents.associateBy { it.id }
                    val locaisIniciais = listarTodos(context).associateBy { it.id }
                    val tombstones = lerExcluidos(context)
                    val agora = RelogioServidor.agora(context)

                    val baixados = linkedMapOf<String, ProgramaTreinoBiblioteca>()
                    val removidos = mutableSetOf<String>()
                    val carimbados = mutableMapOf<String, Long>()
                    var mudouTombstones = false

                    suspend fun enviar(prog: ProgramaTreinoBiblioteca) {
                        val ts = if (prog.atualizadoEm > 0L) prog.atualizadoEm else agora
                        if (prog.atualizadoEm <= 0L) carimbados[prog.id] = ts
                        col.document(prog.id).set(
                            mapOf(
                                "payloadJson" to programaParaPayload(prog, ts),
                                "atualizadoEm" to ts,
                                "excluido" to false
                            )
                        ).await()
                    }

                    val todosIds = linkedSetOf<String>().apply {
                        addAll(locaisIniciais.keys); addAll(remotos.keys); addAll(tombstones.keys)
                    }

                    for (id in todosIds) {
                        val local = locaisIniciais[id]
                        val doc = remotos[id]
                        val remotoExcluido = doc?.getBoolean("excluido") == true
                        val payloadRemoto = doc?.getString("payloadJson").orEmpty()
                        val remotoVivo = doc != null && !remotoExcluido && payloadRemoto.isNotBlank()
                        val tsRemoto = doc?.getLong("atualizadoEm")
                            ?: runCatching { JSONObject(payloadRemoto).optLong("atualizadoEm", 0L) }
                                .getOrDefault(0L)
                        val tsExclusao = tombstones[id]

                        // 1) Exclusão feita neste aparelho
                        if (tsExclusao != null) {
                            if (remotoVivo && tsRemoto > tsExclusao) {
                                // Editado em outro aparelho depois da exclusão: restaura.
                                tombstones.remove(id); mudouTombstones = true
                                baixados[id] = programaDePayload(id, payloadRemoto, tsRemoto)
                            } else if (!remotoExcluido || tsRemoto < tsExclusao) {
                                col.document(id).set(
                                    mapOf(
                                        "excluido" to true,
                                        "atualizadoEm" to tsExclusao,
                                        "payloadJson" to ""
                                    )
                                ).await()
                            }
                            continue
                        }

                        // 2) Excluído em outro aparelho
                        if (remotoExcluido) {
                            if (local != null) {
                                if (local.atualizadoEm > tsRemoto) enviar(local) else removidos.add(id)
                            }
                            continue
                        }

                        // 3) Existe só aqui / só na nuvem
                        if (local != null && !remotoVivo) { enviar(local); continue }
                        if (local == null) {
                            if (remotoVivo) baixados[id] = programaDePayload(id, payloadRemoto, tsRemoto)
                            continue
                        }

                        // 4) Existe nos dois lados: vence o mais recente
                        when {
                            local.atualizadoEm > tsRemoto -> enviar(local)
                            local.atualizadoEm < tsRemoto ->
                                baixados[id] = programaDePayload(id, payloadRemoto, tsRemoto)
                            else -> {
                                // Mesmo carimbo (ex.: dados antigos sem carimbo): confere o conteúdo.
                                val assRemota = runCatching { JSONObject(payloadRemoto).optString("assinatura") }
                                    .getOrDefault("")
                                if (assRemota.isNotBlank() && assRemota != calcularAssinaturaPrograma(local)) {
                                    enviar(local)
                                }
                            }
                        }
                    }

                    // Aplica no armazenamento local apenas o que o sync decidiu alterar,
                    // sobre a lista ATUAL (preserva edições feitas enquanto o sync rodava).
                    if (baixados.isNotEmpty() || removidos.isNotEmpty() || carimbados.isNotEmpty()) {
                        val atual = listarTodos(context).toMutableList()
                        var mudou = false
                        for ((id, prog) in baixados) {
                            val i = atual.indexOfFirst { it.id == id }
                            val baseTs = locaisIniciais[id]?.atualizadoEm
                            if (i >= 0) {
                                if (baseTs != null && atual[i].atualizadoEm != baseTs) continue
                                atual[i] = prog
                            } else {
                                if (baseTs != null) continue // apagado durante o sync
                                atual.add(prog)
                            }
                            mudou = true
                        }
                        for (id in removidos) {
                            val i = atual.indexOfFirst { it.id == id }
                            if (i >= 0 && atual[i].atualizadoEm == locaisIniciais[id]?.atualizadoEm) {
                                atual.removeAt(i); mudou = true
                            }
                        }
                        for ((id, ts) in carimbados) {
                            val i = atual.indexOfFirst { it.id == id }
                            if (i >= 0 && atual[i].atualizadoEm == 0L) {
                                atual[i] = atual[i].copy(atualizadoEm = ts); mudou = true
                            }
                        }
                        if (mudou) persistir(context, atual)
                    }
                    if (mudouTombstones) salvarExcluidos(context, tombstones)
                    true
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.e("BibliotecaSync", "Erro ao sincronizar biblioteca de programas.", e)
                    false
                }
            }
        }

    suspend fun excluirProgramaCompletoComAlunos(
        context: Context,
        programa: ProgramaTreinoBiblioteca,
        treinoRepository: TreinoRepository
    ) {
        excluirPrograma(context, programa.id)

        val db = FitCareDatabase.getDatabase(context)
        val treinoDao = db.treinoDao()
        val eventoStorage = EventoAlunoStorage(context)
        val todosTreinos = treinoRepository.listarTodosTreinos().first()
        val tagBib = "[BIB:${programa.id}]"
        val sufixoLegado = " • ${programa.nome.trim()}"

        fun pertenceEstritamenteAoPrograma(nomeTreino: String, obsTreino: String): Boolean {
            val n = nomeTreino.trim()
            val o = obsTreino.trim()
            return o.contains(tagBib, ignoreCase = true) ||
                    (sufixoLegado.length > 4 && n.endsWith(sufixoLegado, ignoreCase = true))
        }

        val treinosVinculados = todosTreinos.filter { t ->
            pertenceEstritamenteAoPrograma(t.nome, t.observacoes)
        }

        for (treino in treinosVinculados) {
            runCatching {
                treinoDao.excluirExerciciosDoTreino(treino.id)
                treinoDao.excluirTreino(treino)
            }
        }

        eventoStorage.listarTodos().filter { ev ->
            ev.tipo.equals("Treino", ignoreCase = true) && ev.contatoAcao.contains(
                tagBib,
                ignoreCase = true
            )
        }.forEach { eventoStorage.excluir(it.id) }

        withContext(Dispatchers.IO) {
            val firestore = com.google.firebase.firestore.FirebaseFirestore.getInstance()
            val uidProf = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
            if (!uidProf.isNullOrBlank()) {
                runCatching {
                    // Mantém o documento como "excluído" para que os outros aparelhos removam o programa.
                    firestore.collection("usuarios").document(uidProf)
                        .collection("biblioteca_programas").document(programa.id)
                        .set(
                            mapOf(
                                "excluido" to true,
                                "atualizadoEm" to RelogioServidor.agora(context),
                                "payloadJson" to ""
                            )
                        ).await()
                }
            }
            val fbIds = mutableSetOf<String>()
            for (alId in todosTreinos.map { it.alunoId }.distinct()) {
                db.alunoDao().buscarPorIdDireto(alId)?.firebaseId?.takeIf { it.isNotBlank() }
                    ?.let { fbIds.add(it) }
            }
            if (!uidProf.isNullOrBlank()) {
                runCatching {
                    firestore.collection("alunos").whereEqualTo("professorUid", uidProf).get()
                        .await()
                        .documents.forEach { fbIds.add(it.id) }
                }
            }
            for (alunoFbId in fbIds) {
                runCatching {
                    val treinosSnap =
                        firestore.collection("alunos").document(alunoFbId).collection("treinos")
                            .get().await()
                    for (tDoc in treinosSnap.documents) {
                        if (pertenceEstritamenteAoPrograma(
                                tDoc.getString("nome").orEmpty(),
                                tDoc.getString("observacoes").orEmpty()
                            )
                        ) {
                            tDoc.reference.delete().await()
                        }
                    }
                }
            }
        }
    }

    suspend fun atribuirProgramaParaAlunos(
        context: Context,
        programa: ProgramaTreinoBiblioteca,
        alunosIds: List<Long>,
        dataInicio: String,
        dataFim: String,
        treinoRepository: TreinoRepository
    ): Pair<Int, Int> {
        val eventoStorage = EventoAlunoStorage(context)
        val db = FitCareDatabase.getDatabase(context)
        val treinoDao = db.treinoDao()
        val assinaturaAtual = calcularAssinaturaPrograma(programa)
        val tagBib = "[BIB:${programa.id}]"
        val tagHash = "[HASH:$assinaturaAtual]"
        val sufixoLegado = " • ${programa.nome.trim()}"

        var processados = 0
        var ignoradosSemMudanca = 0
        val treinosExcedentesParaRemover = mutableListOf<TreinoEntity>()

        for (alunoId in alunosIds) {
            val treinosExistentesAluno = treinoRepository.listarTreinosDoAluno(alunoId).first()
            val treinosDoMesmoPrograma = treinosExistentesAluno.filter { t ->
                t.observacoes.contains(tagBib, ignoreCase = true) ||
                        (sufixoLegado.length > 4 && t.nome.endsWith(
                            sufixoLegado,
                            ignoreCase = true
                        ))
            }
            val jaIdentico = treinosDoMesmoPrograma.isNotEmpty() &&
                    treinosDoMesmoPrograma.size == programa.fichas.size &&
                    treinosDoMesmoPrograma.all {
                        it.observacoes.contains(tagHash) &&
                                it.dataInicio.trim() == dataInicio.trim() &&
                                it.dataFim.trim() == dataFim.trim()
                    }
            if (jaIdentico) {
                ignoradosSemMudanca++
                continue
            }

            val usadosIds = mutableSetOf<Long>()
            val totalFichas = programa.fichas.size

            for (ficha in programa.fichas) {
                val tituloFicha = if (ficha.nome.contains(programa.nome, ignoreCase = true)) {
                    ficha.nome.trim()
                } else {
                    "${ficha.nome.trim()} • ${programa.nome.trim()}"
                }
                val obsComMeta = buildString {
                    if (ficha.observacoes.isNotBlank()) append(ficha.observacoes.trim())
                    if (totalFichas > 1) {
                        if (isNotEmpty()) append(" | ")
                        append("Programa com $totalFichas fichas (${programa.nome.trim()})")
                    }
                    if (isNotEmpty()) append(" ")
                    append("$tagBib $tagHash")
                }

                val treinoCorrespondente = treinosDoMesmoPrograma.firstOrNull { t ->
                    t.id !in usadosIds && (
                            t.nome.equals(tituloFicha, ignoreCase = true) ||
                                    t.nome.startsWith(ficha.nome.trim(), ignoreCase = true)
                            )
                }

                val idTreinoAlvo = if (treinoCorrespondente != null) {
                    usadosIds.add(treinoCorrespondente.id)
                    treinoRepository.atualizarTreino(
                        treinoCorrespondente.copy(
                            nome = tituloFicha,
                            descricao = ficha.descricao.ifBlank { programa.objetivo },
                            dataInicio = dataInicio,
                            dataFim = dataFim,
                            observacoes = obsComMeta
                        )
                    )
                    treinoDao.excluirExerciciosDoTreino(treinoCorrespondente.id)
                    treinoCorrespondente.id
                } else {
                    val novoId = treinoRepository.inserirTreino(
                        TreinoEntity(
                            alunoId = alunoId,
                            nome = tituloFicha,
                            descricao = ficha.descricao.ifBlank { programa.objetivo },
                            dataInicio = dataInicio,
                            dataFim = dataFim,
                            observacoes = obsComMeta
                        )
                    )
                    usadosIds.add(novoId)
                    novoId
                }

                ficha.exercicios.filter { it.nome.isNotBlank() }.forEachIndexed { idx, ex ->
                    val obsEx = SubstituicaoExercicio.montarObs(ex.descanso, ex.observacoes)
                    treinoRepository.inserirExercicio(
                        ExercicioEntity(
                            treinoId = idTreinoAlvo,
                            nome = ex.nome.trim(),
                            series = ex.series.trim().ifBlank { "3" },
                            repeticoes = ex.repeticoes.trim().ifBlank { "12" },
                            carga = ex.carga.trim(),
                            observacoes = obsEx,
                            ordem = idx,
                            videoTipo = if (ex.videoUrl.isBlank()) "" else ex.videoTipo,
                            videoUrl = ex.videoUrl.trim(),
                            videoNome = ex.videoNome.trim()
                        )
                    )
                }
            }

            treinosExcedentesParaRemover.addAll(
                treinosDoMesmoPrograma.filter { it.id !in usadosIds }
            )

            val eventoExistente = eventoStorage.listarPorAluno(alunoId).firstOrNull {
                it.tipo.equals("Treino", ignoreCase = true) && it.contatoAcao.contains(
                    tagBib,
                    ignoreCase = true
                )
            }
            eventoStorage.inserir(
                EventoAluno(
                    id = eventoExistente?.id ?: java.util.UUID.randomUUID().mostSignificantBits.and(
                        Long.MAX_VALUE
                    ),
                    alunoId = alunoId,
                    tipo = "Treino",
                    data = dataInicio,
                    titulo = "Programa: ${programa.nome.trim()} (${programa.fichas.size} ficha(s))",
                    descricao = programa.objetivo,
                    contatoAcao = "Programa atribuído/atualizado da biblioteca. $tagBib"
                )
            )
            processados++
        }

        if (processados > 0) {
            val sync = FirestoreSyncService(db.usuarioDao(), db)
            for (excedente in treinosExcedentesParaRemover) {
                runCatching {
                    treinoDao.excluirExerciciosDoTreino(excedente.id)
                    treinoDao.excluirTreino(excedente)
                    withContext(Dispatchers.IO) { sync.excluirTreinoRemotoPorId(excedente) }
                }
            }
            withContext(Dispatchers.IO) {
                runCatching { sync.sincronizarTreinos() }
            }
        }
        return processados to ignoradosSemMudanca
    }
}

fun abrirCalendarioData(
    context: Context,
    dataAtualStr: String,
    onDataSelecionada: (String) -> Unit
) {
    val fmt = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).apply { isLenient = false }
    val cal = Calendar.getInstance()
    runCatching { fmt.parse(dataAtualStr.trim()) }.getOrNull()?.let { cal.time = it }
    DatePickerDialog(
        context,
        { _, ano, mes, dia ->
            val novoCal = Calendar.getInstance().apply { set(ano, mes, dia) }
            onDataSelecionada(fmt.format(novoCal.time))
        },
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH),
        cal.get(Calendar.DAY_OF_MONTH)
    ).show()
}

@Composable
fun TelaBibliotecaProgramasTreino(
    repository: AlunoRepository,
    treinoRepository: TreinoRepository,
    onVoltar: () -> Unit,
    onInicio: () -> Unit = {},
    onAlunos: () -> Unit = {},
    onTreinos: () -> Unit = {},
    onExercicios: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var programas by remember { mutableStateOf(BibliotecaProgramasStorage.listarTodos(context)) }
    var statusSyncBib by remember { mutableStateOf("Sincronizando com a nuvem...") }
    var syncBibEmAndamento by remember { mutableStateOf(true) }
    var tentativaSyncBib by remember { mutableIntStateOf(0) }
    LaunchedEffect(tentativaSyncBib) {
        syncBibEmAndamento = true
        statusSyncBib = "Sincronizando com a nuvem..."
        val ok = BibliotecaProgramasStorage.sincronizarBibliotecaComFirestore(context)
        programas = BibliotecaProgramasStorage.listarTodos(context)
        statusSyncBib = if (ok) {
            "Sincronizado com a nuvem às " +
                    SimpleDateFormat("HH:mm", Locale("pt", "BR")).format(Date())
        } else {
            "Falha na sincronização. Toque para tentar novamente."
        }
        syncBibEmAndamento = false
    }
    var pastaSelecionada by remember { mutableStateOf("Todas") }
    var busca by remember { mutableStateOf("") }
    var programaEditando by remember { mutableStateOf<ProgramaTreinoBiblioteca?>(null) }
    var fichaEditandoIndex by remember { mutableIntStateOf(-1) }
    var programaParaClonarAluno by remember { mutableStateOf<ProgramaTreinoBiblioteca?>(null) }
    var programaParaClonarPasta by remember { mutableStateOf<ProgramaTreinoBiblioteca?>(null) }
    var programaParaExcluir by remember { mutableStateOf<ProgramaTreinoBiblioteca?>(null) }
    val alunos by repository.listarAlunos().collectAsState(initial = emptyList())
    // Nível 3: Tela dedicada de edição de UMA ficha específica (Treino A, B, C, D, E...)
    if (programaEditando != null && fichaEditandoIndex in programaEditando!!.fichas.indices) {
        val prog = programaEditando!!
        val fichaAtual = prog.fichas[fichaEditandoIndex]
        TelaEditarFichaPrograma(
            nomePrograma = prog.nome,
            ficha = fichaAtual,
            onVoltar = { fichaEditandoIndex = -1 },
            onSalvarFicha = { fichaSalva ->
                val novasFichas = prog.fichas.toMutableList().apply {
                    set(fichaEditandoIndex, fichaSalva)
                }
                val progAtualizado = prog.copy(fichas = novasFichas)
                BibliotecaProgramasStorage.salvarPrograma(context, progAtualizado)
                programas = BibliotecaProgramasStorage.listarTodos(context)
                programaEditando = progAtualizado
                fichaEditandoIndex = -1
                Toast.makeText(context, "${fichaSalva.nome} salva!", Toast.LENGTH_SHORT).show()
            }
        )
        return
    }
    // Nível 2: Tela do Programa contendo suas múltiplas fichas (A, B, C, D, E...)
    if (programaEditando != null) {
        val prog = programaEditando!!
        var nomeProg by remember(prog.id) { mutableStateOf(prog.nome) }
        var pastaProg by remember(prog.id) { mutableStateOf(prog.pasta) }
        var objetivoProg by remember(prog.id) { mutableStateOf(prog.objetivo) }
        var erroProg by remember { mutableStateOf<String?>(null) }
        val letrasDisponiveis = listOf("A", "B", "C", "D", "E", "F", "G")
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(if (temaEscuroAtivoState) Color(0xFF0F1722) else Color(0xFFF5F9FC))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            CabecalhoPadrao(
                titulo = "Programa de Treino",
                onVoltar = { programaEditando = null }
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = nomeProg,
                    onValueChange = { nomeProg = it; erroProg = null },
                    label = { Text("Nome do programa *") },
                    placeholder = { Text("Ex.: Hipertrofia Iniciante ABCD") },
                    isError = nomeProg.isBlank(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = pastaProg,
                        onValueChange = { pastaProg = it },
                        label = { Text("Pasta / Categoria") },
                        placeholder = { Text("Ex.: Hipertrofia, Emagrecimento") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = objetivoProg,
                        onValueChange = { objetivoProg = it },
                        label = { Text("Objetivo") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                androidx.compose.foundation.lazy.LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(CatalogoExerciciosStorage.GRUPOS_MUSCULARES_DISPONIVEIS.size) { gIdx ->
                        val cat = CatalogoExerciciosStorage.GRUPOS_MUSCULARES_DISPONIVEIS[gIdx]
                        FilterChip(
                            selected = pastaProg.equals(cat, ignoreCase = true),
                            onClick = { pastaProg = cat },
                            label = { Text(cat, fontSize = 11.sp) }
                        )
                    }
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Fichas do Programa (${prog.fichas.size})",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (prog.fichas.size < letrasDisponiveis.size) {
                        Button(
                            onClick = {
                                val proxLetra = letrasDisponiveis[prog.fichas.size]
                                val novaFicha = FichaTreinoModel(
                                    letra = proxLetra,
                                    nome = "Treino $proxLetra"
                                )
                                val atualizado = prog.copy(
                                    nome = nomeProg,
                                    pasta = pastaProg,
                                    objetivo = objetivoProg,
                                    fichas = prog.fichas + novaFicha
                                )
                                programaEditando = atualizado
                            }
                        ) {
                            Text("+ Ficha ${letrasDisponiveis[prog.fichas.size]}")
                        }
                    }
                }
                Text(
                    text = "Cada ficha (A, B, C, D, E...) abre em sua própria tela para edição detalhada dos exercícios.",
                    fontSize = 12.sp,
                    color = Color.Gray
                )
                prog.fichas.forEachIndexed { idx, ficha ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val atualizado = prog.copy(
                                    nome = nomeProg.ifBlank { "Programa sem nome" },
                                    pasta = pastaProg.ifBlank { "Geral" },
                                    objetivo = objetivoProg
                                )
                                programaEditando = atualizado
                                fichaEditandoIndex = idx
                            },
                        shape = RoundedCornerShape(14.dp),
                        elevation = CardDefaults.cardElevation(2.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .background(Color(0xFF002B5C), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = ficha.letra,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ficha.nome,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                                val qtdEx = ficha.exercicios.count { it.nome.isNotBlank() }
                                Text(
                                    text = "$qtdEx exercício(s) • Toque para editar ficha ›",
                                    fontSize = 12.sp,
                                    color = Color(0xFF2878B9)
                                )
                            }
                            if (prog.fichas.size > 1) {
                                IconButton(
                                    onClick = {
                                        val filtradas =
                                            prog.fichas.filterIndexed { i, _ -> i != idx }
                                        programaEditando = prog.copy(fichas = filtradas)
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Remover ficha",
                                        tint = Color(0xFFD32F2F)
                                    )
                                }
                            }
                        }
                    }
                }
                erroProg?.let {
                    Text(
                        it,
                        color = Color(0xFFD32F2F),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { programaEditando = null },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Voltar")
                }
                Button(
                    onClick = {

                        if (nomeProg.isBlank()) {
                            erroProg = "Informe o nome do programa de treino."
                            return@Button
                        }
                        val nomesFichasNorm =
                            prog.fichas.map { it.nome.trim().lowercase(Locale.ROOT) }
                        if (nomesFichasNorm.size != nomesFichasNorm.distinct().size) {
                            erroProg =
                                "Cada ficha do programa deve ter um nome único (ex.: Treino A, Treino B)."
                            return@Button
                        }
                        val salvo = prog.copy(
                            nome = nomeProg.trim(),
                            pasta = pastaProg.trim().ifBlank { "Geral" },
                            objetivo = objetivoProg.trim()
                        )
                        BibliotecaProgramasStorage.salvarPrograma(context, salvo)
                        programas = BibliotecaProgramasStorage.listarTodos(context)
                        programaEditando = null
                        Toast.makeText(
                            context,
                            "Programa salvo na biblioteca!",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (nomeProg.isBlank()) Color(0xFFD32F2F) else Color(
                            0xFF002B5C
                        )
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Salvar Programa", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
        return
    }
// Nível 1: Listagem da Biblioteca de Treinos Predefinidos com Pastas, Duplicar e Clonar
    val pastas = remember(programas) {
        (listOf("Todas") +
                CatalogoExerciciosStorage.GRUPOS_MUSCULARES_DISPONIVEIS +
                programas.map { it.pasta })
            .distinct()
    }

    val programasFiltrados = remember(programas, pastaSelecionada, busca) {
        programas.filter { p ->
            val okPasta =
                pastaSelecionada == "Todas" || p.pasta.equals(
                    pastaSelecionada,
                    ignoreCase = true
                )
            val okBusca = busca.isBlank() ||
                    p.nome.contains(busca.trim(), ignoreCase = true) ||
                    p.objetivo.contains(busca.trim(), ignoreCase = true)
            okPasta && okBusca
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (temaEscuroAtivoState) Color(0xFF0F1722) else Color(0xFFF5F9FC))
            .statusBarsPadding()
    ) {
        CabecalhoPadrao(
            titulo = "Biblioteca de Treinos",
            onVoltar = onVoltar
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Programas Predefinidos",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Monte programas completos (A, B, C, D, E) e atribua para um ou vários alunos.",
                        fontSize = 12.sp,
                        color = Color.Gray
                    )
                }
                Button(
                    onClick = {
                        programaEditando = ProgramaTreinoBiblioteca(
                            nome = "",
                            pasta = if (pastaSelecionada != "Todas") pastaSelecionada else "Geral"
                        )
                    }
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Novo")
                }
            }
            OutlinedTextField(
                value = busca,
                onValueChange = { busca = it },
                placeholder = { Text("Buscar programa na biblioteca...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pastas.forEach { pasta ->
                    FilterChip(
                        selected = pastaSelecionada == pasta,
                        onClick = { pastaSelecionada = pasta },
                        label = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.Folder,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(pasta, fontSize = 12.sp)
                            }
                        }
                    )
                }
            }
            if (programasFiltrados.isEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Nenhum programa predefinido nesta pasta.",
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Toque em + Novo para montar uma rotina com fichas A, B, C, D ou E.",
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            color = Color.Gray
                        )
                    }
                }
            } else {
                programasFiltrados.forEach { prog ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { programaEditando = prog },
                        shape = RoundedCornerShape(14.dp),
                        elevation = CardDefaults.cardElevation(2.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Folder,
                                            contentDescription = null,
                                            tint = Color(0xFF2878B9),
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = prog.pasta.uppercase(),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF2878B9)
                                        )
                                    }
                                    Text(
                                        text = prog.nome,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${prog.fichas.size} ficha(s): " +
                                                prog.fichas.joinToString(", ") { it.letra } +
                                                if (prog.objetivo.isNotBlank()) " • ${prog.objetivo}" else "",
                                        fontSize = 12.sp,
                                        color = Color.Gray
                                    )
                                }
                                IconButton(onClick = { programaParaExcluir = prog }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Excluir",
                                        tint = Color(0xFFD32F2F)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        BibliotecaProgramasStorage.duplicarPrograma(
                                            context,
                                            prog
                                        )
                                        programas =
                                            BibliotecaProgramasStorage.listarTodos(context)
                                        Toast.makeText(
                                            context,
                                            "Programa duplicado!",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(
                                        horizontal = 6.dp,
                                        vertical = 6.dp
                                    )
                                ) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Duplicar", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = { programaParaClonarPasta = prog },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(
                                        horizontal = 6.dp,
                                        vertical = 6.dp
                                    )
                                ) {
                                    Icon(
                                        Icons.Default.Folder,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Clonar Pasta", fontSize = 11.sp)
                                }
                                Button(
                                    onClick = { programaParaClonarAluno = prog },
                                    modifier = Modifier.weight(1.15f),
                                    contentPadding = PaddingValues(
                                        horizontal = 6.dp,
                                        vertical = 6.dp
                                    )
                                ) {
                                    Icon(
                                        Icons.Default.PersonAdd,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Atribuir Aluno", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        // Linha de status da nuvem (compacta) logo acima da barra de navegação
        val falhaSyncBib = statusSyncBib.startsWith("Falha")
        val corFundoStatus = if (temaEscuroAtivoState) Color(0xFF172331) else Color.White
        val corTextoStatus = if (temaEscuroAtivoState) Color(0xFFA2B5C8) else Color(0xFF526579)
        Surface(color = corFundoStatus, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (falhaSyncBib) Icons.Default.CloudOff else Icons.Default.CloudDone,
                    contentDescription = null,
                    tint = if (falhaSyncBib) Color(0xFFD32F2F) else Color(0xFF2E9E5B),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${programas.size} programa(s) • ${programas.sumOf { it.fichas.size }} ficha(s) • " +
                            statusSyncBib.removeSuffix(" Toque para tentar novamente."),
                    fontSize = 10.sp,
                    color = if (falhaSyncBib) Color(0xFFD32F2F) else corTextoStatus,
                    maxLines = 2,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { tentativaSyncBib++ },
                    enabled = !syncBibEmAndamento,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (syncBibEmAndamento) "Sincronizando..." else "Sincronizar",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        // Mesma barra de navegação do Dashboard (Início, Alunos, Treinos, Exercícios)
        DashboardBottomBar(
            telaAtual = AppScreen.Treinos,
            onInicio = onInicio,
            onAlunos = onAlunos,
            onTreinos = onTreinos,
            onExercicios = onExercicios
        )
    }
// Diálogo Clonar para Outra Pasta da Biblioteca
    programaParaClonarPasta?.let { progAlvo ->
        var novaPasta by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { programaParaClonarPasta = null },
            title = { Text("Clonar para outra pasta") },
            text = {
                OutlinedTextField(
                    value = novaPasta,
                    onValueChange = { novaPasta = it },
                    label = { Text("Nome da pasta de destino") },
                    placeholder = { Text("Ex.: Avançado, Reabilitação") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = novaPasta.isNotBlank(),
                    onClick = {
                        BibliotecaProgramasStorage.duplicarPrograma(
                            context,
                            progAlvo,
                            novaPasta.trim()
                        )
                        programas = BibliotecaProgramasStorage.listarTodos(context)
                        programaParaClonarPasta = null
                        Toast.makeText(
                            context,
                            "Programa clonado para a pasta $novaPasta!",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                ) { Text("CLONAR") }
            },
            dismissButton = {
                TextButton(onClick = { programaParaClonarPasta = null }) { Text("CANCELAR") }
            }
        )
    }
// Diálogo Clonar / Atribuir Programa para 1 ou vários Alunos
    programaParaClonarAluno?.let { progAlvo ->
        val alunosSelecionados = remember { mutableStateMapOf<Long, Boolean>() }
        var dtInicio by remember {
            mutableStateOf(SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(Date()))
        }
        var dtFim by remember { mutableStateOf("") }
        var atribuindo by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!atribuindo) programaParaClonarAluno = null },
            title = { Text("Atribuir \"${progAlvo.nome}\"") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Selecione o período e um ou mais alunos:", fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = dtInicio,
                            onValueChange = { dtInicio = it },
                            readOnly = true,
                            label = { Text("Início") },
                            trailingIcon = {
                                IconButton(onClick = {
                                    abrirCalendarioData(
                                        context,
                                        dtInicio
                                    ) { dtInicio = it }
                                }) {
                                    Icon(
                                        Icons.Default.DateRange,
                                        contentDescription = "Calendário"
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = dtFim,
                            onValueChange = { dtFim = it },
                            readOnly = true,
                            label = { Text("Término") },
                            trailingIcon = {
                                IconButton(onClick = {
                                    abrirCalendarioData(context, dtFim) {
                                        dtFim = it
                                    }
                                }) {
                                    Icon(
                                        Icons.Default.DateRange,
                                        contentDescription = "Calendário"
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    HorizontalDivider()
                    alunos.forEach { al ->
                        val marcado = alunosSelecionados[al.id] == true
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { alunosSelecionados[al.id] = !marcado }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = marcado,
                                onCheckedChange = { alunosSelecionados[al.id] = it }
                            )
                            Text(al.nome, fontSize = 14.sp)
                        }
                    }
                }
            },
            confirmButton = {
                val idsMarcados = alunosSelecionados.filterValues { it }.keys.toList()
                TextButton(
                    enabled = idsMarcados.isNotEmpty() && dtInicio.isNotBlank() && !atribuindo,
                    onClick = {
                        scope.launch {
                            atribuindo = true
                            try {
                                val (atualizados, ignorados) = BibliotecaProgramasStorage.atribuirProgramaParaAlunos(
                                    context = context,
                                    programa = progAlvo,
                                    alunosIds = idsMarcados,
                                    dataInicio = dtInicio,
                                    dataFim = dtFim,
                                    treinoRepository = treinoRepository
                                )
                                val msgFeedback = when {
                                    atualizados > 0 && ignorados > 0 ->
                                        "$atualizados aluno(s) atualizado(s) e $ignorados já estava(m) com este programa sem alterações."

                                    atualizados > 0 ->
                                        "Programa atribuído/atualizado para $atualizados aluno(s)!"

                                    else ->
                                        "Este programa já está atribuído ao(s) aluno(s) selecionado(s) sem alterações."
                                }
                                Toast.makeText(context, msgFeedback, Toast.LENGTH_LONG).show()
                                programaParaClonarAluno = null
                            } catch (e: Exception) {
                                Toast.makeText(
                                    context,
                                    e.message ?: "Erro ao atribuir.",
                                    Toast.LENGTH_LONG
                                ).show()
                            } finally {
                                atribuindo = false
                            }
                        }
                    }
                ) {
                    Text(if (atribuindo) "ATRIBUINDO..." else "ATRIBUIR (${idsMarcados.size})")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !atribuindo,
                    onClick = { programaParaClonarAluno = null }) {
                    Text("CANCELAR")
                }
            }
        )
    }
    programaParaExcluir?.let { progDel ->
        var excluindoProg by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { if (!excluindoProg) programaParaExcluir = null },
            title = {
                Text(
                    text = "Excluir programa da biblioteca?",
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFD32F2F)
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Programa: \"${progDel.nome}\"",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = "ESSA BIBLIOTECA TAMBÉM SERÁ EXCLUÍDA PARA OS ALUNOS PERTENCENTES À ELA.",
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFD32F2F),
                        fontSize = 13.sp
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !excluindoProg,
                    onClick = {
                        scope.launch {
                            excluindoProg = true
                            try {
                                BibliotecaProgramasStorage.excluirProgramaCompletoComAlunos(
                                    context = context,
                                    programa = progDel,
                                    treinoRepository = treinoRepository
                                )
                                programas = BibliotecaProgramasStorage.listarTodos(context)
                                programaParaExcluir = null
                                Toast.makeText(
                                    context,
                                    "Biblioteca e treinos vinculados excluídos com sucesso!",
                                    Toast.LENGTH_LONG
                                ).show()
                            } finally {
                                excluindoProg = false
                            }
                        }
                    }
                ) {
                    Text(
                        text = if (excluindoProg) "EXCLUINDO..." else "EXCLUIR TUDO",
                        color = Color(0xFFD32F2F),
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !excluindoProg,
                    onClick = { programaParaExcluir = null }
                ) {
                    Text("CANCELAR")
                }
            }
        )
    }
}

@Composable
private fun TelaEditarFichaPrograma(
    nomePrograma: String,
    ficha: FichaTreinoModel,
    onVoltar: () -> Unit,
    onSalvarFicha: (FichaTreinoModel) -> Unit
) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    var nomeFicha by remember { mutableStateOf(ficha.nome) }
    var descricaoFicha by remember { mutableStateOf(ficha.descricao) }
    var observacoesFicha by remember { mutableStateOf(ficha.observacoes) }
    val exercicios = remember {
        mutableStateListOf<ExercicioFichaModel>().apply {
            addAll(ficha.exercicios)
        }
    }
    val exerciciosExpandidos = remember {
        mutableStateMapOf<Int, Boolean>()
    }
    var menuOpcoesIndex by remember { mutableIntStateOf(-1) }
    var indiceSubstituindoExercicio by remember { mutableIntStateOf(-1) }
    var modoVinculoAtual by remember { mutableStateOf(ModoVinculoExercicio.SUBSTITUIR) }
    var etapaTriSet by remember { mutableIntStateOf(2) }

    var indiceSelecionandoUnico by remember { mutableIntStateOf(-1) }

    var mostrarReplicador by remember { mutableStateOf(false) }
    var seriesModelo by remember { mutableStateOf("3") }
    var repsModelo by remember { mutableStateOf("12") }
    var abrirCatalogoMulti by remember { mutableStateOf(false) }
    var camposFaltando by remember { mutableStateOf<List<String>>(emptyList()) }
    var mostrarPopupObrigatorios by remember { mutableStateOf(false) }
    var videoPreviewFicha by remember { mutableStateOf<Triple<String, String, String>?>(null) }

    val reordenacao = remember { ReordenacaoState() }
    EfeitoAutoScrollReordenacao(reordenacao, scrollState)

    val temPendenciaObrigatoria = nomeFicha.isBlank() ||
            exercicios.any { it.nome.isBlank() || it.series.isBlank() || it.repeticoes.isBlank() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (temaEscuroAtivoState) Color(0xFF0F1722) else Color(0xFFF5F9FC))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        CabecalhoPadrao(
            titulo = "${ficha.nome} • $nomePrograma",
            onVoltar = onVoltar
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .viewportReordenacao(reordenacao)
                .verticalScroll(scrollState)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = nomeFicha,
                onValueChange = { nomeFicha = it },
                label = { Text("Nome da ficha *") },
                isError = nomeFicha.isBlank(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = descricaoFicha,
                onValueChange = { descricaoFicha = it },
                label = { Text("Foco / Descrição da ficha") },
                placeholder = { Text("Ex.: Peito, Ombro e Tríceps") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { mostrarReplicador = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.Repeat,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Replicar Séries/Reps", fontSize = 11.sp)
                }
                Button(
                    onClick = { abrirCatalogoMulti = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Catálogo (Vários)", fontSize = 11.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(modifier = Modifier.weight(1f))
                val algumFechado = exercicios.indices.any { exerciciosExpandidos[it] != true }
                TextButton(
                    onClick = {
                        exercicios.indices.forEach {
                            exerciciosExpandidos[it] = algumFechado
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (algumFechado) "Expandir todos" else "Recolher todos",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF2878B9)
                    )
                }
            }

            exercicios.forEachIndexed { index, ex ->
                val expandido = exerciciosExpandidos[index] == true
                val estaArrastando = reordenacao.indice == index
                val erroEx = ex.nome.isBlank() || ex.series.isBlank() || ex.repeticoes.isBlank()
                val substitutoAtual =
                    remember(ex.observacoes) { SubstituicaoExercicio.nome(ex.observacoes) }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .blocoReordenavel(reordenacao, index),
                    border = bordaBloco(
                        arrastando = estaArrastando,
                        comErro = erroEx && camposFaltando.isNotEmpty(),
                        destaque = Color(0xFF2878B9),
                        erro = Color(0xFFD32F2F),
                        neutra = Color(0xFFEAF3F9)
                    ),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = corFundoBloco(
                            arrastando = estaArrastando,
                            base = MaterialTheme.colorScheme.surface,
                            destaque = Color(0xFF2878B9)
                        )
                    ),
                    elevation = CardDefaults.cardElevation(if (estaArrastando) 12.dp else 1.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CabecalhoBlocoExercicio(
                            nome = ex.nome,
                            substituto = substitutoAtual,
                            biSet = SubstituicaoExercicio.nomeBiSet(ex.observacoes),
                            superSet = SubstituicaoExercicio.nomeSuperSet(ex.observacoes),
                            triSet = SubstituicaoExercicio.nomeTriSet(ex.observacoes),
                            arrastando = estaArrastando,
                            expandido = expandido,
                            erroNome = ex.nome.isBlank() && camposFaltando.isNotEmpty(),
                            corTextoPrincipal = MaterialTheme.colorScheme.onSurface,
                            corTextoSecundario = Color.Gray,
                            corDestaque = Color(0xFF2878B9),
                            corErro = Color(0xFFD32F2F),
                            alca = Modifier.alcaReordenar(
                                state = reordenacao,
                                index = index,
                                haptic = haptic,
                                totalItens = { exercicios.size },
                                espacoEntreBlocosDp = 10f,
                                aoTrocar = { de, para ->
                                    exercicios.trocarPosicoes(de, para)
                                    val expDe = exerciciosExpandidos[de] ?: false
                                    val expPara = exerciciosExpandidos[para] ?: false
                                    exerciciosExpandidos[de] = expPara
                                    exerciciosExpandidos[para] = expDe
                                }
                            ),
                            menuAberto = menuOpcoesIndex == index,
                            onAbrirMenu = { menuOpcoesIndex = index },
                            onFecharMenu = { menuOpcoesIndex = -1 },
                            onClickNome = { indiceSelecionandoUnico = index },
                            onSubstituir = {
                                modoVinculoAtual = ModoVinculoExercicio.SUBSTITUIR
                                indiceSubstituindoExercicio = index
                            },
                            onRemoverSubstituicao = {
                                exercicios[index] = ex.copy(
                                    observacoes = SubstituicaoExercicio.remover(ex.observacoes)
                                )
                            },
                            onBiSet = {
                                modoVinculoAtual = ModoVinculoExercicio.BI_SET
                                indiceSubstituindoExercicio = index
                            },
                            onRemoverBiSet = {
                                exercicios[index] = ex.copy(
                                    observacoes = SubstituicaoExercicio.removerBiSet(ex.observacoes)
                                )
                            },
                            onSuperSet = {
                                modoVinculoAtual = ModoVinculoExercicio.SUPER_SET
                                indiceSubstituindoExercicio = index
                            },
                            onRemoverSuperSet = {
                                exercicios[index] = ex.copy(
                                    observacoes = SubstituicaoExercicio.removerSuperSet(ex.observacoes)
                                )
                            },
                            onTriSet = {
                                modoVinculoAtual = ModoVinculoExercicio.TRI_SET
                                etapaTriSet = 2
                                indiceSubstituindoExercicio = index
                            },
                            onRemoverTriSet = {
                                exercicios[index] = ex.copy(
                                    observacoes = SubstituicaoExercicio.removerTriSet(ex.observacoes)
                                )
                            },
                            onExcluir = {
                                if (exercicios.size > 1) {
                                    exercicios.removeAt(index)
                                    exerciciosExpandidos.clear()
                                } else {
                                    exercicios[0] = ExercicioFichaModel()
                                }
                            },
                            onAlternarExpandir = { exerciciosExpandidos[index] = !expandido }
                        )
                        if (expandido) {
                            val secundario = SubstituicaoExercicio.obterSecundario(ex.observacoes)
                            val corDestaqueEditor = Color(0xFF2878B9)
                            val corCardSecundarioEditor = if (temaEscuroAtivoState) {
                                Color(0xFF1E2D3D)
                            } else {
                                Color(0xFFF0F6FC)
                            }

                            @Composable
                            fun CardPrincipalEditor(modifier: Modifier = Modifier) {
                                Column(
                                    modifier = modifier,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (secundario != null) {
                                        Text(
                                            text = "1º Exercício (Principal)",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = corDestaqueEditor
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = ex.series,
                                            onValueChange = {
                                                exercicios[index] = ex.copy(series = it)
                                            },
                                            label = { Text("Séries", fontSize = 11.sp) },
                                            singleLine = true,
                                            modifier = Modifier.weight(0.85f)
                                        )
                                        OutlinedTextField(
                                            value = ex.repeticoes,
                                            onValueChange = {
                                                exercicios[index] = ex.copy(repeticoes = it)
                                            },
                                            label = { Text("Reps", fontSize = 11.sp) },
                                            singleLine = true,
                                            modifier = Modifier.weight(1.1f)
                                        )
                                        OutlinedTextField(
                                            value = ex.carga,
                                            onValueChange = {
                                                exercicios[index] = ex.copy(carga = it)
                                            },
                                            label = { Text("Carga", fontSize = 11.sp) },
                                            singleLine = true,
                                            modifier = Modifier.weight(0.95f)
                                        )
                                        CampoDescansoFormatado(
                                            valor = ex.descanso,
                                            onValorChange = {
                                                exercicios[index] = ex.copy(descanso = it)
                                            },
                                            modifier = Modifier.weight(1.15f)
                                        )
                                    }
                                    OutlinedTextField(
                                        value = ex.nome,
                                        onValueChange = { exercicios[index] = ex.copy(nome = it) },
                                        label = { Text("Nome do exercício") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = SubstituicaoExercicio.obsParaEdicao(ex.observacoes),
                                        onValueChange = { novaObs ->
                                            val tagAtual = SubstituicaoExercicio.tag(ex.observacoes)
                                            exercicios[index] = ex.copy(
                                                observacoes = SubstituicaoExercicio.combinar(
                                                    novaObs,
                                                    tagAtual
                                                )
                                            )
                                        },
                                        label = { Text("Observações / instruções") },
                                        minLines = 2,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = ex.videoUrl,
                                        onValueChange = { url ->
                                            exercicios[index] = ex.copy(
                                                videoUrl = url,
                                                videoTipo = if (url.isBlank()) "" else if (url.startsWith(
                                                        "/"
                                                    )
                                                ) "LOCAL" else "LINK"
                                            )
                                        },
                                        label = { Text("Link do vídeo (YouTube/URL)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    val urlPreviewBib = ex.videoUrl.ifBlank {
                                        CatalogoExerciciosStorage.videoDoCatalogo(context, ex.nome)
                                    }
                                    if (urlPreviewBib.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            CardPreviewVideoExercicio(
                                                tituloExercicio = ex.nome.ifBlank { "Exercício" },
                                                videoUrl = urlPreviewBib,
                                                videoTipo = ex.videoTipo.ifBlank {
                                                    if (urlPreviewBib.startsWith("/")) "LOCAL" else "LINK"
                                                },
                                                modifier = Modifier
                                                    .width(96.dp)
                                                    .height(72.dp),
                                                onAbrirPlayer = {
                                                    videoPreviewFicha = Triple(
                                                        ex.nome.ifBlank { "Exercício" },
                                                        urlPreviewBib,
                                                        ex.videoTipo.ifBlank {
                                                            if (urlPreviewBib.startsWith("/")) "LOCAL" else "LINK"
                                                        }
                                                    )
                                                }
                                            )
                                            Text(
                                                text = "Toque para pré-visualizar o vídeo",
                                                fontSize = 12.sp,
                                                color = Color.Gray,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }

                            if (secundario == null) {
                                CardPrincipalEditor(modifier = Modifier.fillMaxWidth())
                            } else {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    // Quadrado 1: Exercício Principal
                                    Surface(
                                        modifier = Modifier.width(335.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        color = corCardSecundarioEditor
                                    ) {
                                        CardPrincipalEditor(modifier = Modifier.padding(12.dp))
                                    }

                                    // Quadrado 2: Exercício Conjugado (Bi-set / Super-set)
                                    Surface(
                                        modifier = Modifier.width(335.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        color = corCardSecundarioEditor
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = when (secundario.tipo) {
                                                    "BISET" -> "2º Exercício (Bi-set)"
                                                    "TRISET" -> "2º Exercício (Tri-set)"
                                                    else -> "2º Exercício (Super-set)"
                                                },
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = when (secundario.tipo) {
                                                    "BISET" -> Color(0xFF1B8A5A)
                                                    "TRISET" -> Color(0xFF7C3AED)
                                                    else -> Color(0xFFD97706)
                                                }
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                OutlinedTextField(
                                                    value = secundario.series,
                                                    onValueChange = {
                                                        val atual = secundario.copy(series = it)
                                                        exercicios[index] = ex.copy(
                                                            observacoes = SubstituicaoExercicio.salvarSecundario(
                                                                ex.observacoes,
                                                                atual
                                                            )
                                                        )
                                                    },
                                                    label = { Text("Séries", fontSize = 11.sp) },
                                                    singleLine = true,
                                                    modifier = Modifier.weight(0.85f)
                                                )
                                                OutlinedTextField(
                                                    value = secundario.repeticoes,
                                                    onValueChange = {
                                                        val atual = secundario.copy(repeticoes = it)
                                                        exercicios[index] = ex.copy(
                                                            observacoes = SubstituicaoExercicio.salvarSecundario(
                                                                ex.observacoes,
                                                                atual
                                                            )
                                                        )
                                                    },
                                                    label = { Text("Reps", fontSize = 11.sp) },
                                                    singleLine = true,
                                                    modifier = Modifier.weight(1.1f)
                                                )
                                                OutlinedTextField(
                                                    value = secundario.carga,
                                                    onValueChange = {
                                                        val atual = secundario.copy(carga = it)
                                                        exercicios[index] = ex.copy(
                                                            observacoes = SubstituicaoExercicio.salvarSecundario(
                                                                ex.observacoes,
                                                                atual
                                                            )
                                                        )
                                                    },
                                                    label = { Text("Carga", fontSize = 11.sp) },
                                                    singleLine = true,
                                                    modifier = Modifier.weight(0.95f)
                                                )
                                                CampoDescansoFormatado(
                                                    valor = secundario.descanso,
                                                    onValorChange = {
                                                        val atual = secundario.copy(descanso = it)
                                                        exercicios[index] = ex.copy(
                                                            observacoes = SubstituicaoExercicio.salvarSecundario(
                                                                ex.observacoes,
                                                                atual
                                                            )
                                                        )
                                                    },
                                                    modifier = Modifier.weight(1.15f)
                                                )
                                            }
                                            OutlinedTextField(
                                                value = secundario.nome,
                                                onValueChange = {
                                                    val atual = secundario.copy(nome = it)
                                                    exercicios[index] = ex.copy(
                                                        observacoes = SubstituicaoExercicio.salvarSecundario(
                                                            ex.observacoes,
                                                            atual
                                                        )
                                                    )
                                                },
                                                label = { Text("Nome do 2º exercício") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = secundario.observacoes,
                                                onValueChange = {
                                                    val atual = secundario.copy(observacoes = it)
                                                    exercicios[index] = ex.copy(
                                                        observacoes = SubstituicaoExercicio.salvarSecundario(
                                                            ex.observacoes,
                                                            atual
                                                        )
                                                    )
                                                },
                                                label = { Text("Observações / instruções") },
                                                minLines = 2,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = secundario.videoUrl,
                                                onValueChange = { url ->
                                                    val atual = secundario.copy(
                                                        videoUrl = url,
                                                        videoTipo = if (url.isBlank()) "" else if (url.startsWith(
                                                                "/"
                                                            )
                                                        ) "LOCAL" else "LINK"
                                                    )
                                                    exercicios[index] = ex.copy(
                                                        observacoes = SubstituicaoExercicio.salvarSecundario(
                                                            ex.observacoes,
                                                            atual
                                                        )
                                                    )
                                                },
                                                label = { Text("Link do vídeo (YouTube/URL)") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            val urlPreviewSecBib = secundario.videoUrl.ifBlank {
                                                CatalogoExerciciosStorage.videoDoCatalogo(context, secundario.nome)
                                            }
                                            if (urlPreviewSecBib.isNotBlank()) {
                                                Spacer(modifier = Modifier.height(8.dp))
                                                CardPreviewVideoExercicio(
                                                    tituloExercicio = secundario.nome.ifBlank { "2º exercício" },
                                                    videoUrl = urlPreviewSecBib,
                                                    videoTipo = secundario.videoTipo.ifBlank {
                                                        if (urlPreviewSecBib.startsWith("/")) "LOCAL" else "LINK"
                                                    },
                                                    modifier = Modifier
                                                        .width(96.dp)
                                                        .height(72.dp),
                                                    onAbrirPlayer = {
                                                        videoPreviewFicha = Triple(
                                                            secundario.nome.ifBlank { "2º exercício" },
                                                            urlPreviewSecBib,
                                                            secundario.videoTipo.ifBlank {
                                                                if (urlPreviewSecBib.startsWith("/")) "LOCAL" else "LINK"
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    }

                                    // Quadrado 3: 3º exercício do Tri-set
                                    if (secundario.tipo == "TRISET") {
                                        val terciario = SubstituicaoExercicio.obterTerciario(ex.observacoes)
                                        Surface(
                                            modifier = Modifier.width(335.dp),
                                            shape = RoundedCornerShape(12.dp),
                                            color = corCardSecundarioEditor
                                        ) {
                                            if (terciario != null) {
                                                CardExercicioConjugadoEditor(
                                                    titulo = "3º Exercício (Tri-set)",
                                                    corTitulo = Color(0xFF7C3AED),
                                                    dados = terciario,
                                                    rotuloNome = "Nome do 3º exercício",
                                                    onAlterar = { novoTer ->
                                                        exercicios[index] = ex.copy(
                                                            observacoes = SubstituicaoExercicio.salvarSecundario(
                                                                ex.observacoes,
                                                                secundario,
                                                                novoTer
                                                            )
                                                        )
                                                    }
                                                )
                                            } else {
                                                Column(
                                                    modifier = Modifier.padding(12.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text(
                                                        text = "3º Exercício (Tri-set)",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = Color(0xFF7C3AED)
                                                    )
                                                    OutlinedButton(
                                                        onClick = {
                                                            modoVinculoAtual = ModoVinculoExercicio.TRI_SET
                                                            etapaTriSet = 3
                                                            indiceSubstituindoExercicio = index
                                                        },
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Text("Escolher 3º exercício")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    val novoIdx = exercicios.size
                    exercicios.add(
                        ExercicioFichaModel(
                            series = seriesModelo,
                            repeticoes = repsModelo
                        )
                    )
                    exerciciosExpandidos[novoIdx] = false
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("+ Adicionar exercício")
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(onClick = onVoltar, modifier = Modifier.weight(1f)) {
                Text("Cancelar")
            }
            Button(
                onClick = {
                    val faltando = mutableListOf<String>()
                    if (nomeFicha.isBlank()) faltando.add("• Nome da ficha")
                    exercicios.forEachIndexed { i, e ->
                        if (e.nome.isBlank()) faltando.add("• Nome do exercício ${i + 1}")
                        if (e.series.isBlank()) faltando.add("• Séries do exercício ${i + 1}")
                        if (e.repeticoes.isBlank()) faltando.add("• Repetições do exercício ${i + 1}")
                    }
                    if (faltando.isNotEmpty()) {
                        camposFaltando = faltando
                        mostrarPopupObrigatorios = true
                        return@Button
                    }
                    onSalvarFicha(
                        ficha.copy(
                            nome = nomeFicha.trim(),
                            descricao = descricaoFicha.trim(),
                            observacoes = observacoesFicha.trim(),
                            exercicios = exercicios.toList()
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (temPendenciaObrigatoria) Color(0xFFD32F2F) else Color(
                        0xFF002B5C
                    )
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text("Salvar Ficha", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
    if (mostrarReplicador) {
        AlertDialog(
            onDismissRequest = { mostrarReplicador = false },
            title = { Text("Replicar Séries e Repetições") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Defina o padrão abaixo para aplicar em todos os ${exercicios.size} exercícios (você poderá editar individualmente depois):",
                        fontSize = 12.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = seriesModelo,
                            onValueChange = { seriesModelo = it },
                            label = { Text("Séries") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = repsModelo,
                            onValueChange = { repsModelo = it },
                            label = { Text("Repetições") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        for (i in exercicios.indices) {
                            val novasSeries = seriesModelo.trim().ifBlank { exercicios[i].series }
                            val novasReps = repsModelo.trim().ifBlank { exercicios[i].repeticoes }
                            val secAtual = SubstituicaoExercicio.obterSecundario(exercicios[i].observacoes)
                            val terAtual = SubstituicaoExercicio.obterTerciario(exercicios[i].observacoes)
                            val obsAtualizada = if (secAtual != null) {
                                SubstituicaoExercicio.salvarSecundario(
                                    exercicios[i].observacoes,
                                    secAtual.copy(series = novasSeries, repeticoes = novasReps),
                                    terAtual?.copy(series = novasSeries, repeticoes = novasReps)
                                )
                            } else {
                                exercicios[i].observacoes
                            }
                            exercicios[i] = exercicios[i].copy(
                                series = novasSeries,
                                repeticoes = novasReps,
                                observacoes = obsAtualizada
                            )
                        }

                        mostrarReplicador = false
                        Toast.makeText(
                            context,
                            "Séries e repetições replicadas!",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                ) { Text("APLICAR A TODOS") }
            },
            dismissButton = {
                TextButton(onClick = { mostrarReplicador = false }) { Text("CANCELAR") }
            }
        )
    }
    if (indiceSelecionandoUnico in exercicios.indices) {
        DialogoCatalogoExercicios(
            context = context,
            permitirMultiSelecao = false,
            onDismiss = { indiceSelecionandoUnico = -1 },
            onSelecionarItem = { item ->
                val idx = indiceSelecionandoUnico
                if (idx in exercicios.indices) {
                    exercicios[idx] = exercicios[idx].copy(
                        nome = item.nome,
                        videoTipo = if (item.videoUrl.startsWith("/")) "LOCAL" else if (item.videoUrl.isNotBlank()) "LINK" else "",
                        videoUrl = item.videoUrl
                    )
                }
                indiceSelecionandoUnico = -1
            }
        )
    }
    if (abrirCatalogoMulti) {
        DialogoCatalogoExercicios(
            context = context,
            permitirMultiSelecao = true,
            onDismiss = { abrirCatalogoMulti = false },
            onSelecionarItem = { item ->
                if (exercicios.size == 1 && exercicios[0].nome.isBlank()) {
                    exercicios[0] = exercicios[0].copy(
                        nome = item.nome,
                        videoTipo = if (item.videoUrl.startsWith("/")) "LOCAL" else if (item.videoUrl.isNotBlank()) "LINK" else "",
                        videoUrl = item.videoUrl
                    )
                } else {
                    exercicios.add(
                        ExercicioFichaModel(
                            nome = item.nome,
                            series = seriesModelo,
                            repeticoes = repsModelo,
                            videoTipo = if (item.videoUrl.startsWith("/")) "LOCAL" else if (item.videoUrl.isNotBlank()) "LINK" else "",
                            videoUrl = item.videoUrl
                        )
                    )
                }
            },
            onSelecionarVarios = { itens ->
                itens.forEach { item ->
                    if (exercicios.size == 1 && exercicios[0].nome.isBlank()) {
                        exercicios[0] = exercicios[0].copy(
                            nome = item.nome,
                            videoTipo = if (item.videoUrl.startsWith("/")) "LOCAL" else if (item.videoUrl.isNotBlank()) "LINK" else "",
                            videoUrl = item.videoUrl
                        )
                    } else {
                        exercicios.add(
                            ExercicioFichaModel(
                                nome = item.nome,
                                series = seriesModelo,
                                repeticoes = repsModelo,
                                videoTipo = if (item.videoUrl.startsWith("/")) "LOCAL" else if (item.videoUrl.isNotBlank()) "LINK" else "",
                                videoUrl = item.videoUrl
                            )
                        )
                    }
                }
                abrirCatalogoMulti = false
            }
        )
    }
    if (indiceSubstituindoExercicio in exercicios.indices) {
        val idxSub = indiceSubstituindoExercicio
        val exAlvo = exercicios[idxSub]
        key(etapaTriSet, modoVinculoAtual) {
            DialogoSubstituirExercicio(
                nomeOriginal = exAlvo.nome,
                modo = modoVinculoAtual,
                etapaTriSet = etapaTriSet,
                onDismiss = { indiceSubstituindoExercicio = -1 },
                onEscolher = { opcaoSub ->
                    val escolhendoTerceiro =
                        modoVinculoAtual == ModoVinculoExercicio.TRI_SET && etapaTriSet == 3
                    exercicios[idxSub] = exAlvo.copy(
                        observacoes = if (escolhendoTerceiro) {
                            SubstituicaoExercicio.aplicarTerceiro(
                                observacoes = exAlvo.observacoes,
                                nomeAlvo = opcaoSub.nome,
                                videoUrl = opcaoSub.videoUrl
                            )
                        } else {
                            SubstituicaoExercicio.aplicarVinculo(
                                observacoes = exAlvo.observacoes,
                                modo = modoVinculoAtual,
                                nomeAlvo = opcaoSub.nome,
                                videoUrl = opcaoSub.videoUrl
                            )
                        }
                    )
                    val msg = when (modoVinculoAtual) {
                        ModoVinculoExercicio.SUBSTITUIR -> "Opção substituta vinculada: ${opcaoSub.nome}"
                        ModoVinculoExercicio.BI_SET -> "Bi-set vinculado: ${opcaoSub.nome}"
                        ModoVinculoExercicio.SUPER_SET -> "Super-set vinculado: ${opcaoSub.nome}"
                        ModoVinculoExercicio.TRI_SET ->
                            if (escolhendoTerceiro) "Tri-set completo: 3º exercício ${opcaoSub.nome}"
                            else "Tri-set: 2º exercício ${opcaoSub.nome}. Agora escolha o 3º."
                    }
                    if (modoVinculoAtual == ModoVinculoExercicio.TRI_SET && !escolhendoTerceiro) {
                        // Continua para a escolha do 3º exercício do tri-set
                        etapaTriSet = 3
                    } else {
                        indiceSubstituindoExercicio = -1
                        etapaTriSet = 2
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            )
        }
    }
    if (mostrarPopupObrigatorios) {
        AlertDialog(
            onDismissRequest = { mostrarPopupObrigatorios = false },
            title = { Text("Campos obrigatórios pendentes", color = Color(0xFFD32F2F)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Preencha os campos destacados em vermelho antes de salvar:")
                    Spacer(Modifier.height(6.dp))
                    camposFaltando.forEach { linha ->
                        Text(linha, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { mostrarPopupObrigatorios = false }) { Text("ENTENDI") }
            }
        )
    }
    videoPreviewFicha?.let { (titulo, url, tipo) ->
        DialogoPlayerVideoExercicio(
            tituloExercicio = titulo,
            videoUrl = url,
            videoTipo = tipo,
            onFechar = { videoPreviewFicha = null }
        )
    }
}