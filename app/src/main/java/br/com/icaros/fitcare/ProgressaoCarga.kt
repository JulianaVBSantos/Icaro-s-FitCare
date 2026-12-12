package br.com.icaros.fitcare

import android.content.Context
import android.graphics.Paint
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.icaros.fitcare.data.AlunoRepository
import br.com.icaros.fitcare.data.FitCareDatabase
import br.com.icaros.fitcare.data.TreinoEntity
import kotlinx.coroutines.flow.flowOf
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RegistroCargaExercicio(
    val data: String,
    val carga: String,
    val timestamp: Long = System.currentTimeMillis()
)

object HistoricoCargasAlunoStorage {

    private const val TAG = "HistoricoCargas"
    private const val COLECAO_HISTORICO = "historico_cargas"

    private fun normalizarNome(nome: String): String =
        nome.trim().lowercase(Locale.ROOT)

    // Id estável do registro na nuvem: o mesmo registro nunca é gravado duas vezes.
    private fun idRegistroRemoto(nomeExercicio: String, timestamp: Long): String =
        "${timestamp}_${Integer.toHexString(normalizarNome(nomeExercicio).hashCode())}"

    private fun prefsDoAluno(context: Context, alunoId: Long) =
        context.getSharedPreferences("fitcare_hist_cargas_permanente_$alunoId", Context.MODE_PRIVATE)

    private fun lerMapa(context: Context, alunoId: Long): JSONObject =
        runCatching {
            JSONObject(prefsDoAluno(context, alunoId).getString("mapa_exercicios", "{}") ?: "{}")
        }.getOrDefault(JSONObject())

    private fun salvarMapa(context: Context, alunoId: Long, mapa: JSONObject) {
        prefsDoAluno(context, alunoId).edit().putString("mapa_exercicios", mapa.toString()).apply()
    }

    private fun ordenarPorTimestamp(arr: JSONArray): JSONArray {
        val itens = (0 until arr.length())
            .mapNotNull { arr.optJSONObject(it) }
            .sortedBy { it.optLong("timestamp") }
        return JSONArray().also { novo -> itens.forEach { novo.put(it) } }
    }

    // Insere o registro no mapa local se ele ainda não existir (mesmo timestamp e carga).
    // Devolve true quando inseriu.
    private fun inserirSeAusente(
        mapa: JSONObject,
        nomeExercicio: String,
        carga: String,
        data: String,
        timestamp: Long
    ): Boolean {
        val chave = normalizarNome(nomeExercicio)
        val objEx = mapa.optJSONObject(chave) ?: JSONObject().apply {
            put("nomeExibicao", nomeExercicio.trim())
            put("registros", JSONArray())
        }
        val arr = objEx.optJSONArray("registros") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            if (r.optLong("timestamp") == timestamp && r.optString("carga") == carga) return false
        }
        arr.put(
            JSONObject().apply {
                put("data", data)
                put("carga", carga)
                put("timestamp", timestamp)
            }
        )
        objEx.put("registros", ordenarPorTimestamp(arr))
        mapa.put(chave, objEx)
        return true
    }

    // Um documento por registro em alunos/{id}/historico_cargas (somente inclusão).
    // Antes o histórico ia num campo único do documento do aluno, e as regras do
    // Firestore negavam essa gravação para o aluno: o professor nunca recebia nada.
    private fun enviarRegistroRemoto(
        alunoFirebaseId: String,
        nomeExercicio: String,
        carga: String,
        data: String,
        timestamp: Long
    ) {
        FirebaseFirestore.getInstance()
            .collection("alunos")
            .document(alunoFirebaseId)
            .collection(COLECAO_HISTORICO)
            .document(idRegistroRemoto(nomeExercicio, timestamp))
            .set(
                mapOf(
                    "nomeExercicio" to nomeExercicio,
                    "carga" to carga,
                    "data" to data,
                    "timestamp" to timestamp
                )
            )
            .addOnFailureListener { e ->
                Log.e(TAG, "Falha ao enviar registro de carga; será reenviado na próxima sincronização.", e)
            }
    }

    fun registrarCarga(
        context: Context,
        alunoId: Long,
        nomeExercicio: String,
        carga: String,
        data: String = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(Date()),
        alunoFirebaseId: String? = null
    ) {
        val nomeLimpo = nomeExercicio.trim()
        val cargaLimpa = carga.trim()
        if (nomeLimpo.isBlank() || cargaLimpa.isBlank()) return

        val raiz = lerMapa(context, alunoId)
        val chave = normalizarNome(nomeLimpo)
        val registrosAtuais = raiz.optJSONObject(chave)?.optJSONArray("registros")
        val ultimo = if (registrosAtuais != null && registrosAtuais.length() > 0) {
            registrosAtuais.optJSONObject(registrosAtuais.length() - 1)
        } else null

        // Evita duplicata idêntica consecutiva na mesma data
        if (ultimo != null && ultimo.optString("carga") == cargaLimpa && ultimo.optString("data") == data) {
            return
        }

        val timestamp = System.currentTimeMillis()
        inserirSeAusente(raiz, nomeLimpo, cargaLimpa, data, timestamp)
        raiz.optJSONObject(chave)?.put("nomeExibicao", nomeLimpo)
        salvarMapa(context, alunoId, raiz)

        if (!alunoFirebaseId.isNullOrBlank()) {
            enviarRegistroRemoto(alunoFirebaseId, nomeLimpo, cargaLimpa, data, timestamp)
        }
    }

    fun obterUltimaCargaSalva(context: Context, alunoId: Long, nomeExercicio: String): String? {
        val prefs = context.getSharedPreferences("fitcare_hist_cargas_permanente_$alunoId", Context.MODE_PRIVATE)
        val raiz = runCatching { JSONObject(prefs.getString("mapa_exercicios", "{}") ?: "{}") }
            .getOrNull() ?: return null
        val objEx = raiz.optJSONObject(normalizarNome(nomeExercicio)) ?: return null
        val arr = objEx.optJSONArray("registros") ?: return null
        if (arr.length() == 0) return null
        return arr.optJSONObject(arr.length() - 1)?.optString("carga")?.takeIf { it.isNotBlank() }
    }

    // Sincroniza nos dois sentidos: traz da nuvem o que falta neste aparelho e envia o que
    // só existe aqui (inclusive histórico antigo que nunca chegou ao servidor).
    // Devolve false quando não foi possível falar com o Firestore.
    suspend fun sincronizarDoFirestore(context: Context, alunoId: Long, alunoFirebaseId: String?): Boolean {
        if (alunoFirebaseId.isNullOrBlank()) return false
        return withContext(Dispatchers.IO) {
            try {
                val docAluno = FirebaseFirestore.getInstance()
                    .collection("alunos")
                    .document(alunoFirebaseId)
                val remotos = docAluno.collection(COLECAO_HISTORICO).get().await().documents
                val idsRemotos = remotos.map { it.id }.toSet()
                val mapa = lerMapa(context, alunoId)

                // 1) nuvem -> aparelho
                for (doc in remotos) {
                    val nome = doc.getString("nomeExercicio").orEmpty()
                    val carga = doc.getString("carga").orEmpty()
                    val data = doc.getString("data").orEmpty()
                    val ts = doc.getLong("timestamp") ?: 0L
                    if (nome.isBlank() || carga.isBlank() || data.isBlank()) continue
                    inserirSeAusente(mapa, nome, carga, data, ts)
                }

                // 2) formato antigo (campo único no cadastro do aluno): só leitura
                val legado = runCatching { docAluno.get().await().getString("historicoCargasJson") }
                    .getOrNull().orEmpty()
                val legadoObj = if (legado.isNotBlank()) runCatching { JSONObject(legado) }.getOrNull() else null
                if (legadoObj != null) {
                    val keys = legadoObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val ex = legadoObj.optJSONObject(k) ?: continue
                        val nome = ex.optString("nomeExibicao").ifBlank { k }
                        val regs = ex.optJSONArray("registros") ?: continue
                        for (i in 0 until regs.length()) {
                            val r = regs.optJSONObject(i) ?: continue
                            val c = r.optString("carga")
                            val d = r.optString("data")
                            if (c.isBlank() || d.isBlank()) continue
                            inserirSeAusente(mapa, nome, c, d, r.optLong("timestamp"))
                        }
                    }
                }
                salvarMapa(context, alunoId, mapa)

                // 3) aparelho -> nuvem (só o que ainda não está lá)
                val chaves = mapa.keys()
                while (chaves.hasNext()) {
                    val k = chaves.next()
                    val ex = mapa.optJSONObject(k) ?: continue
                    val nome = ex.optString("nomeExibicao").ifBlank { k }
                    val regs = ex.optJSONArray("registros") ?: continue
                    for (i in 0 until regs.length()) {
                        val r = regs.optJSONObject(i) ?: continue
                        val ts = r.optLong("timestamp")
                        if (ts <= 0L) continue
                        val id = idRegistroRemoto(nome, ts)
                        if (id in idsRemotos) continue
                        try {
                            docAluno.collection(COLECAO_HISTORICO).document(id).set(
                                mapOf(
                                    "nomeExercicio" to nome,
                                    "carga" to r.optString("carga"),
                                    "data" to r.optString("data"),
                                    "timestamp" to ts
                                )
                            ).await()
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            Log.e(TAG, "Não foi possível enviar um registro antigo de carga.", e)
                        }
                    }
                }
                true
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG, "Erro ao sincronizar o histórico de cargas.", e)
                false
            }
        }
    }

    fun listarTodosExerciciosComHistorico(
        context: Context,
        alunoId: Long
    ): List<Pair<String, List<RegistroCargaExercicio>>> {
        val raiz = lerMapa(context, alunoId)
        val resultado = mutableListOf<Pair<String, List<RegistroCargaExercicio>>>()
        val keys = raiz.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val objEx = raiz.optJSONObject(k) ?: continue
            val nomeExib = objEx.optString("nomeExibicao").ifBlank { k }
            val arr = objEx.optJSONArray("registros") ?: continue
            val regs = buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val d = item.optString("data")
                    val c = item.optString("carga")
                    if (d.isNotBlank() && c.isNotBlank()) {
                        add(RegistroCargaExercicio(d, c, item.optLong("timestamp")))
                    }
                }
            }.sortedBy { it.timestamp }
            if (regs.isNotEmpty()) {
                resultado.add(nomeExib to regs)
            }
        }
        return resultado.sortedBy { it.first.lowercase(Locale.ROOT) }
    }
}

@Composable
fun TelaProgressaoCargaAluno(
    alunoId: Long,
    repository: AlunoRepository,
    onVoltar: () -> Unit
) {
    val context = LocalContext.current
    val aluno by repository.buscarPorId(alunoId).collectAsState(initial = null)
    var busca by remember { mutableStateOf("") }
    var carregandoNuvem by remember(alunoId) { mutableStateOf(true) }
    var listaHistorico by remember(alunoId) {
        mutableStateOf(HistoricoCargasAlunoStorage.listarTodosExerciciosComHistorico(context, alunoId))
    }
    var exercicioSelecionado by remember { mutableStateOf<String?>(null) }
    var falhaSincronizacao by remember(alunoId) { mutableStateOf(false) }
    var fichaSelecionadaId by remember(alunoId) { mutableStateOf<Long?>(null) }
    var mostrarSeletorFicha by remember { mutableStateOf(false) }

    val db = remember { FitCareDatabase.getDatabase(context) }
    val treinosAluno by remember(alunoId) {
        if (alunoId > 0L) db.treinoDao().listarTreinosDoAluno(alunoId) else flowOf(emptyList())
    }.collectAsState(initial = emptyList())

    val nomesExerciciosFicha by produceState(initialValue = emptySet<String>(), fichaSelecionadaId, alunoId) {
        val idFicha = fichaSelecionadaId
        if (idFicha == null || idFicha <= 0L) {
            value = emptySet()
        } else {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    db.treinoDao().listarExerciciosDoAluno(idFicha, alunoId).first()
                        .map { it.nome.trim().lowercase(Locale.ROOT) }
                        .filter { it.isNotBlank() }
                        .toSet()
                }.getOrDefault(emptySet())
            }
        }
    }

    LaunchedEffect(alunoId, aluno?.firebaseId) {
        val fbId = aluno?.firebaseId
        if (!fbId.isNullOrBlank()) {
            carregandoNuvem = true
            falhaSincronizacao = !HistoricoCargasAlunoStorage.sincronizarDoFirestore(context, alunoId, fbId)
            listaHistorico = HistoricoCargasAlunoStorage.listarTodosExerciciosComHistorico(context, alunoId)
            if (exercicioSelecionado == null && listaHistorico.isNotEmpty()) {
                exercicioSelecionado = listaHistorico.first().first
            }
            carregandoNuvem = false
        } else if (aluno != null) {
            carregandoNuvem = false
        }
    }

    val filtrados = remember(busca, listaHistorico, nomesExerciciosFicha, fichaSelecionadaId) {
        val termo = busca.trim()
        var base = listaHistorico
        if (fichaSelecionadaId != null && nomesExerciciosFicha.isNotEmpty() && termo.isBlank()) {
            base = base.filter { (nome, _) ->
                nome.trim().lowercase(Locale.ROOT) in nomesExerciciosFicha
            }
        }
        if (termo.isBlank()) base
        else base.filter { it.first.contains(termo, ignoreCase = true) }
    }

    val itemAtivo = filtrados.firstOrNull { it.first == exercicioSelecionado } ?: filtrados.firstOrNull()
    val fichaAtual = treinosAluno.firstOrNull { it.id == fichaSelecionadaId }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (temaEscuroAtivoState) Color(0xFF0F1722) else Color(0xFFF5F9FC))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        CabecalhoPadrao(
            titulo = "Progressão de carga",
            onVoltar = onVoltar
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Aluno: ${aluno?.nome ?: "Carregando..."}",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = if (temaEscuroAtivoState) Color(0xFFEAF2FA) else Color(0xFF002B5C)
            )
            Text(
                text = "Histórico permanente de cargas por exercício (mantido mesmo após troca de ficha).",
                fontSize = 12.sp,
                color = if (temaEscuroAtivoState) Color(0xFFA2B5C8) else Color(0xFF526579)
            )
            Button(
                onClick = { mostrarSeletorFicha = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = if (fichaAtual != null) {
                        "Ficha: ${fichaAtual.nome}"
                    } else {
                        "SELECIONE A FICHA PARA VERIFICAR A PROGRESSÃO DE CARGA"
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
            if (fichaAtual != null) {
                Text(
                    text = "Mostrando exercícios desta ficha. Use a busca para localizar exercícios de fichas antigas.",
                    fontSize = 12.sp,
                    color = if (temaEscuroAtivoState) Color(0xFFA2B5C8) else Color(0xFF526579)
                )
                TextButton(onClick = {
                    fichaSelecionadaId = null
                    busca = ""
                }) {
                    Text("Limpar seleção de ficha", fontSize = 12.sp)
                }
            }
            if (mostrarSeletorFicha) {
                AlertDialog(
                    onDismissRequest = { mostrarSeletorFicha = false },
                    title = { Text("Fichas atuais do aluno") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (treinosAluno.isEmpty()) {
                                Text("Nenhuma ficha disponível no momento.")
                            } else {
                                treinosAluno.forEach { tr ->
                                    OutlinedButton(
                                        onClick = {
                                            fichaSelecionadaId = tr.id
                                            exercicioSelecionado = null
                                            busca = ""
                                            mostrarSeletorFicha = false
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(tr.nome, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { mostrarSeletorFicha = false }) {
                            Text("Fechar")
                        }
                    }
                )
            }
            if (falhaSincronizacao) {
                Text(
                    text = "Não foi possível atualizar com a nuvem agora. Mostrando o que está salvo neste aparelho.",
                    fontSize = 12.sp,
                    color = Color(0xFFC62828)
                )
            }

            OutlinedTextField(
                value = busca,
                onValueChange = { busca = it },
                label = { Text("Filtrar exercício...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (carregandoNuvem) { CircularProgressIndicator() }
            if (filtrados.isEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (temaEscuroAtivoState) Color(0xFF172331) else Color.White
                    )
                ) {
                    Text(
                        text = "Nenhum histórico de carga registrado para este aluno ainda.",
                        modifier = Modifier.padding(18.dp),
                        fontSize = 13.sp
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    filtrados.forEach { (nomeEx, _) ->
                        FilterChip(
                            selected = itemAtivo?.first == nomeEx,
                            onClick = { exercicioSelecionado = nomeEx },
                            label = { Text(nomeEx, fontSize = 11.sp) }
                        )
                    }
                }
                itemAtivo?.let { (nomeEx, registros) ->
                    val ultimo = registros.last()
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (temaEscuroAtivoState) Color(0xFF172331) else Color.White
                        )
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = nomeEx,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Última carga salva: ${ultimo.carga} (em ${ultimo.data})",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF2E7D32)
                            )
                            Spacer(modifier = Modifier.height(14.dp))
// Gráfico Carga x Data
                            val pontosNumericos = registros.mapNotNull { reg ->
                                val num = Regex("[0-9]+([.,][0-9]+)?")
                                    .find(reg.carga)
                                    ?.value
                                    ?.replace(",", ".")
                                    ?.toFloatOrNull()
                                if (num != null) Triple(reg.data, num, reg.carga) else null
                            }
                            if (pontosNumericos.isNotEmpty()) {
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(190.dp)
                                ) {
                                    val padEsq = 36.dp.toPx()
                                    val padDir = 16.dp.toPx()
                                    val padTop = 20.dp.toPx()
                                    val padBot = 28.dp.toPx()
                                    val w = size.width - padEsq - padDir
                                    val h = size.height - padTop - padBot
                                    val minV = (pontosNumericos.minOf { it.second } - 5f).coerceAtLeast(0f)
                                    val maxV = (pontosNumericos.maxOf { it.second } + 5f).coerceAtLeast(minV + 1f)
                                    val paintTexto = Paint().apply {
                                        color = android.graphics.Color.GRAY
                                        textSize = 9.dp.toPx()
                                        isAntiAlias = true
                                        textAlign = Paint.Align.CENTER
                                    }
                                    val coords = pontosNumericos.mapIndexed { idx, (_, valor, _) ->
                                        val x = if (pontosNumericos.size == 1) padEsq + w / 2f
                                        else padEsq + w * idx / (pontosNumericos.size - 1)
                                        val y = padTop + h * (1f - ((valor - minV) / (maxV - minV)))
                                        Offset(x, y)
                                    }
                                    for (i in 0 until coords.size - 1) {
                                        drawLine(
                                            color = Color(0xFF164A73),
                                            start = coords.getOrNull(i) ?: continue,
                                            end = coords.getOrNull(i + 1) ?: continue,
                                            strokeWidth = 2.5.dp.toPx()
                                        )
                                    }
                                    coords.forEachIndexed { idx, pt ->
                                        drawCircle(
                                            color = Color(0xFF002B5C),
                                            radius = 4.5.dp.toPx(),
                                            center = pt
                                        )
                                        val info = pontosNumericos.getOrNull(idx)
                                        if (info != null) {
                                            drawContext.canvas.nativeCanvas.drawText(
                                                info.third,
                                                pt.x,
                                                pt.y - 8.dp.toPx(),
                                                paintTexto
                                            )
                                            drawContext.canvas.nativeCanvas.drawText(
                                                info.first.take(5),
                                                pt.x,
                                                size.height - 6.dp.toPx(),
                                                paintTexto
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            HorizontalDivider()
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Registros cronológicos (${registros.size})",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            registros.asReversed().forEach { reg ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(text = reg.data, fontSize = 12.sp)
                                    Text(
                                        text = reg.carga,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}