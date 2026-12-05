package br.com.icaros.fitcare

import kotlinx.coroutines.tasks.await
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
    val fichas: List<FichaTreinoModel> = listOf(FichaTreinoModel())
)

object BibliotecaProgramasStorage {
    private const val PREFS = "fitcare_biblioteca_programas"
    private const val CHAVE = "programas_json"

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
                    fichas = fichas.ifEmpty { listOf(FichaTreinoModel()) }
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun salvarPrograma(context: Context, programa: ProgramaTreinoBiblioteca) {
        val lista = listarTodos(context).toMutableList()
        val idx = lista.indexOfFirst { it.id == programa.id }
        if (idx >= 0) lista[idx] = programa else lista.add(0, programa)
        persistir(context, lista)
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
    }

    suspend fun excluirProgramaCompletoComAlunos(
        context: Context,
        programa: ProgramaTreinoBiblioteca,
        treinoRepository: TreinoRepository
    ) {
        excluirPrograma(context, programa.id)

        val db = FitCareDatabase.getDatabase(context)
        val sync = FirestoreSyncService(db.usuarioDao(), db)
        val todosTreinos = treinoRepository.listarTodosTreinos().first()
        val sufixoPrograma = "• ${programa.nome}"
        val metaPrograma = "(${programa.nome})"

        val treinosVinculados = todosTreinos.filter { t ->
            t.nome.endsWith(sufixoPrograma, ignoreCase = true) ||
                    t.nome.equals(programa.nome, ignoreCase = true) ||
                    t.observacoes.contains(metaPrograma, ignoreCase = true) ||
                    programa.fichas.any { f -> t.nome.equals(f.nome, ignoreCase = true) }
        }

        for (treino in treinosVinculados) {
            runCatching { treinoRepository.excluirTreino(treino) }
            withContext(Dispatchers.IO) {
                runCatching { sync.excluirTreinoRemoto(treino) }
            }
        }

        // Varredura adicional no Firestore para apagar qualquer ficha residual desse programa nos alunos
        withContext(Dispatchers.IO) {
            runCatching {
                val uidProf = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: return@runCatching
                val alunosSnap = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                    .collection("alunos")
                    .whereEqualTo("professorUid", uidProf)
                    .get()
                    .await()
                for (alunoDoc in alunosSnap.documents) {
                    val treinosSnap = alunoDoc.reference.collection("treinos").get().await()
                    for (tDoc in treinosSnap.documents) {
                        val nomeDoc = tDoc.getString("nome").orEmpty()
                        val obsDoc = tDoc.getString("observacoes").orEmpty()
                        if (nomeDoc.endsWith(sufixoPrograma, ignoreCase = true) ||
                            nomeDoc.equals(programa.nome, ignoreCase = true) ||
                            obsDoc.contains(metaPrograma, ignoreCase = true)
                        ) {
                            tDoc.reference.delete().await()
                        }
                    }
                }
            }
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
                put("fichas", fichasArr)
            })
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(CHAVE, arr.toString())
            .apply()
    }

    suspend fun atribuirProgramaParaAlunos(
        context: Context,
        programa: ProgramaTreinoBiblioteca,
        alunosIds: List<Long>,
        dataInicio: String,
        dataFim: String,
        treinoRepository: TreinoRepository
    ) {
        val eventoStorage = EventoAlunoStorage(context)
        val hojeCargaStr = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(Date())
        val db = FitCareDatabase.getDatabase(context)

        for (alunoId in alunosIds) {
            val alunoFbId = withContext(Dispatchers.IO) {
                runCatching { db.alunoDao().buscarPorIdDireto(alunoId)?.firebaseId }.getOrNull()
            }
            val totalFichas = programa.fichas.size
            programa.fichas.forEach { ficha ->
                val tituloFicha = if (ficha.nome.contains(programa.nome, ignoreCase = true)) {
                    ficha.nome
                } else {
                    "${ficha.nome} • ${programa.nome}"
                }
                val obsComMeta = buildString {
                    if (ficha.observacoes.isNotBlank()) append(ficha.observacoes.trim())
                    if (totalFichas > 1) {
                        if (isNotEmpty()) append(" | ")
                        append("Programa com $totalFichas fichas (${programa.nome})")
                    }
                }
                val idTreino = treinoRepository.inserirTreino(
                    TreinoEntity(
                        alunoId = alunoId,
                        nome = tituloFicha,
                        descricao = ficha.descricao.ifBlank { programa.objetivo },
                        dataInicio = dataInicio,
                        dataFim = dataFim,
                        observacoes = obsComMeta
                    )
                )
                ficha.exercicios.filter { it.nome.isNotBlank() }.forEachIndexed { idx, ex ->
                    val obsEx = buildString {
                        if (ex.descanso.isNotBlank()) append("Descanso: ${ex.descanso}")
                        if (ex.observacoes.isNotBlank()) {
                            if (isNotEmpty()) append(" • ")
                            append(ex.observacoes)
                        }
                    }
                    treinoRepository.inserirExercicio(
                        ExercicioEntity(
                            treinoId = idTreino,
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
                    if (ex.carga.isNotBlank()) {
                        HistoricoCargasAlunoStorage.registrarCarga(
                            context = context,
                            alunoId = alunoId,
                            nomeExercicio = ex.nome.trim(),
                            carga = ex.carga.trim(),
                            data = hojeCargaStr,
                            alunoFirebaseId = alunoFbId
                        )
                    }
                }
            }
            eventoStorage.inserir(
                EventoAluno(
                    id = System.currentTimeMillis() + alunoId,
                    alunoId = alunoId,
                    tipo = "Treino",
                    data = dataInicio,
                    titulo = "Programa: ${programa.nome} (${programa.fichas.size} ficha(s))",
                    descricao = programa.objetivo,
                    contatoAcao = "Programa clonado da biblioteca."
                )
            )
        }
        withContext(Dispatchers.IO) {
            runCatching {
                FirestoreSyncService(db.usuarioDao(), db).sincronizarTreinos()
            }
        }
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
    onVoltar: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var programas by remember { mutableStateOf(BibliotecaProgramasStorage.listarTodos(context)) }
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
                        val salvo = prog.copy(
                            nome = nomeProg.trim(),
                            pasta = pastaProg.trim().ifBlank { "Geral" },
                            objetivo = objetivoProg.trim()
                        )
                        BibliotecaProgramasStorage.salvarPrograma(context, salvo)
                        programas = BibliotecaProgramasStorage.listarTodos(context)
                        programaEditando = null
                        Toast.makeText(context, "Programa salvo na biblioteca!", Toast.LENGTH_SHORT)
                            .show()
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
        listOf("Todas") + programas.map { it.pasta }.distinct().sorted()
    }
    val programasFiltrados = remember(programas, pastaSelecionada, busca) {
        programas.filter { p ->
            val okPasta =
                pastaSelecionada == "Todas" || p.pasta.equals(pastaSelecionada, ignoreCase = true)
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
            .navigationBarsPadding()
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
                                    Text(
                                        text = "📁 ${prog.pasta.uppercase()}",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF2878B9)
                                    )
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
                                        BibliotecaProgramasStorage.duplicarPrograma(context, prog)
                                        programas = BibliotecaProgramasStorage.listarTodos(context)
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
                                    Icon(Icons.Default.DateRange, contentDescription = "Calendário")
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
                                    Icon(Icons.Default.DateRange, contentDescription = "Calendário")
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
                                BibliotecaProgramasStorage.atribuirProgramaParaAlunos(
                                    context = context,
                                    programa = progAlvo,
                                    alunosIds = idsMarcados,
                                    dataInicio = dtInicio,
                                    dataFim = dtFim,
                                    treinoRepository = treinoRepository
                                )
                                Toast.makeText(
                                    context,
                                    "Programa atribuído para ${idsMarcados.size} aluno(s)!",
                                    Toast.LENGTH_LONG
                                ).show()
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
                TextButton(enabled = !atribuindo, onClick = { programaParaClonarAluno = null }) {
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
// Replicador de Séries e Repetições
    var mostrarReplicador by remember { mutableStateOf(false) }
    var seriesModelo by remember { mutableStateOf("3") }
    var repsModelo by remember { mutableStateOf("12") }
// Multisseleção no catálogo
    var abrirCatalogoMulti by remember { mutableStateOf(false) }
// Validação visual em vermelho
    var camposFaltando by remember { mutableStateOf<List<String>>(emptyList()) }
    var mostrarPopupObrigatorios by remember { mutableStateOf(false) }
// Arrastar após segurar 2 segundos + menor sensibilidade + auto-scroll
    var indiceArrastando by remember { mutableIntStateOf(-1) }
    var arrastoLiberado by remember { mutableStateOf(false) }
    var deslocamentoY by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(indiceArrastando, arrastoLiberado) {
        if (indiceArrastando >= 0 && arrastoLiberado) {
            while (indiceArrastando >= 0 && arrastoLiberado) {
                if (deslocamentoY > 90f) {
                    scrollState.scrollTo((scrollState.value + 28).coerceAtMost(scrollState.maxValue))
                } else if (deslocamentoY < -90f) {
                    scrollState.scrollTo((scrollState.value - 28).coerceAtLeast(0))
                }
                delay(30L)
            }
        }
    }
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
// Botão Replicar Séries e Repetições + Adicionar vários do Catálogo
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
                    Text("+ Catálogo (Vários)", fontSize = 11.sp)
                }
            }
            Text(
                text = "Dica: Segure o ícone ≡ por 2 segundos para reordenar os exercícios.",
                fontSize = 11.sp,
                color = Color.Gray
            )
            exercicios.forEachIndexed { index, ex ->
                val estaArrastando = indiceArrastando == index && arrastoLiberado
                val erroEx = ex.nome.isBlank() || ex.series.isBlank() || ex.repeticoes.isBlank()
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (estaArrastando) 2f else 0f)
                        .graphicsLayer {
                            translationY = if (estaArrastando) deslocamentoY else 0f
                            shadowElevation = if (estaArrastando) 14f else 2f
                        },
                    border = if (erroEx && camposFaltando.isNotEmpty()) {
                        BorderStroke(1.5.dp, Color(0xFFD32F2F))
                    } else null,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Alça de arrasto: exige segurar por 2 segundos e tem sensibilidade reduzida (220f)
                            Box(
                                modifier = Modifier
                                    .size(width = 36.dp, height = 46.dp)
                                    .pointerInput(exercicios.size) {
                                        val limiarTroca = 220f
                                        var liberadoPorTempo = false
                                        var timerJob: kotlinx.coroutines.Job? = null
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                indiceArrastando = index
                                                arrastoLiberado = false
                                                liberadoPorTempo = false
                                                deslocamentoY = 0f
                                                timerJob?.cancel()
                                                timerJob = scope.launch {
                                                    delay(1500L)
                                                    if (indiceArrastando == index) {
                                                        liberadoPorTempo = true
                                                        arrastoLiberado = true
                                                        haptic.performHapticFeedback(
                                                            androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                                                        )
                                                    }
                                                }
                                            },
                                            onDragEnd = {
                                                timerJob?.cancel()
                                                indiceArrastando = -1
                                                arrastoLiberado = false
                                                liberadoPorTempo = false
                                                deslocamentoY = 0f
                                            },
                                            onDragCancel = {
                                                timerJob?.cancel()
                                                indiceArrastando = -1
                                                arrastoLiberado = false
                                                liberadoPorTempo = false
                                                deslocamentoY = 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                if (!liberadoPorTempo) return@detectDragGesturesAfterLongPress
                                                deslocamentoY += dragAmount.y
                                                val atual = indiceArrastando
                                                if (atual in exercicios.indices) {
                                                    if (deslocamentoY > limiarTroca && atual < exercicios.lastIndex) {
                                                        val item = exercicios.removeAt(atual)
                                                        exercicios.add(atual + 1, item)
                                                        indiceArrastando = atual + 1
                                                        deslocamentoY -= limiarTroca
                                                    } else if (deslocamentoY < -limiarTroca && atual > 0) {
                                                        val item = exercicios.removeAt(atual)
                                                        exercicios.add(atual - 1, item)
                                                        indiceArrastando = atual - 1
                                                        deslocamentoY += limiarTroca
                                                    }
                                                }
                                            }
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "≡",
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (estaArrastando) Color(0xFF2878B9) else Color.Gray
                                )
                            }

                            OutlinedTextField(
                                value = ex.nome,
                                onValueChange = { exercicios[index] = ex.copy(nome = it) },
                                label = { Text("Exercício ${index + 1} *") },
                                isError = ex.nome.isBlank() && camposFaltando.isNotEmpty(),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            if (exercicios.size > 1) {
                                IconButton(onClick = { exercicios.removeAt(index) }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Remover",
                                        tint = Color(0xFFD32F2F)
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = ex.series,
                                onValueChange = { exercicios[index] = ex.copy(series = it) },
                                label = { Text("Séries *", fontSize = 10.sp) },
                                isError = ex.series.isBlank() && camposFaltando.isNotEmpty(),
                                singleLine = true,
                                modifier = Modifier.weight(0.9f)
                            )
                            OutlinedTextField(
                                value = ex.repeticoes,
                                onValueChange = { exercicios[index] = ex.copy(repeticoes = it) },
                                label = { Text("Reps *", fontSize = 10.sp) },
                                isError = ex.repeticoes.isBlank() && camposFaltando.isNotEmpty(),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = ex.carga,
                                onValueChange = { exercicios[index] = ex.copy(carga = it) },
                                label = { Text("Carga", fontSize = 10.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = ex.descanso,
                                onValueChange = { exercicios[index] = ex.copy(descanso = it) },
                                label = { Text("Descanso", fontSize = 10.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1.1f)
                            )
                        }
                    }
                }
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
                            exercicios[i] = exercicios[i].copy(
                                series = seriesModelo.trim().ifBlank { exercicios[i].series },
                                repeticoes = repsModelo.trim().ifBlank { exercicios[i].repeticoes }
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
}