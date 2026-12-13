package br.com.icaros.fitcare

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import org.json.JSONObject

enum class ModoVinculoExercicio {
    SUBSTITUIR,
    BI_SET,
    SUPER_SET,
    TRI_SET
}

data class DadosExercicioSecundario(
    val tipo: String = "BISET", // "BISET", "SUPERSET" ou "TRISET" (no tri-set o 2º e o 3º exercício usam "TRISET")
    val nome: String = "",
    val series: String = "3",
    val repeticoes: String = "12",
    val carga: String = "",
    val descanso: String = "00:00",
    val observacoes: String = "",
    val videoTipo: String = "",
    val videoUrl: String = "",
    val videoNome: String = ""
)

/**
 * Converte qualquer entrada numérica no padrão fixo 00:00 deslocando os dígitos da direita para a esquerda
 * (ex.: "3" -> "00:03", "30" -> "00:30", "300" -> "03:00", "3000" -> "30:00").
 */
fun formatarDescansoInput(entrada: String): String {
    val digitos = entrada.filter { it.isDigit() }.takeLast(4).padStart(4, '0')
    return "${digitos.substring(0, 2)}:${digitos.substring(2, 4)}"
}

/**
 * Campo de descanso com máscara fixa 00:00 onde o cursor fica posicionado e cada número digitado
 * desloca os dígitos para a posição correta sem pular nos dois pontos.
 */
@Composable
fun CampoDescansoFormatado(
    valor: String,
    onValorChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val textoFormatado = remember(valor) {
        if (valor.isBlank()) "00:00" else formatarDescansoInput(valor)
    }
    OutlinedTextField(
        value = TextFieldValue(
            text = textoFormatado,
            selection = TextRange(textoFormatado.length)
        ),
        onValueChange = { tfv ->
            val novoTexto = tfv.text
            val digitosAntes = textoFormatado.filter { it.isDigit() }
            val digitosDepois = novoTexto.filter { it.isDigit() }
            val atualizado = when {
                digitosDepois.length < digitosAntes.length -> {
                    // Apagou dígito: desloca para a direita preenchendo zero à esquerda
                    ("0" + digitosDepois).takeLast(4)
                }
                digitosDepois.length > digitosAntes.length -> {
                    // Digitou novo número: pega o último dígito inserido e desloca da direita para a esquerda
                    val ultimoDigito = novoTexto.lastOrNull { it.isDigit() } ?: '0'
                    (digitosAntes + ultimoDigito).takeLast(4)
                }
                else -> digitosDepois.padStart(4, '0')
            }
            onValorChange("${atualizado.substring(0, 2)}:${atualizado.substring(2, 4)}")
        },
        label = { Text("Descanso", fontSize = 10.sp) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = modifier
    )
}

/**
 * Utilitários para metadados internos do treino (tags de biblioteca) e vínculos de exercício:
 * [SUB:Nome|url], [BISET:Nome|url], [SUPERSET:Nome|url], [TRISET:Nome|url], [SEC:{json}], [TER:{json}]
 * (TER = 3º exercício do tri-set; tudo continua dentro de `observacoes`, sem mudar o banco)
 * Compatível 100% com o banco Room v17 sem migração destrutiva.
 */
object SubstituicaoExercicio {
    private val REGEX_TAGS_EXERCICIO = Regex("""\[(SUB|BISET|SUPERSET|TRISET|SEC|TER):[^\]]*\]\s*""")
    private val REGEX_SUB = Regex("""\[SUB:([^|\]]*)""")
    private val REGEX_BISET = Regex("""\[BISET:([^|\]]*)""")
    private val REGEX_SUPERSET = Regex("""\[SUPERSET:([^|\]]*)""")
    private val REGEX_SEC = Regex("""\[SEC:([^\]]*)\]""")
    private val REGEX_TER = Regex("""\[TER:([^\]]*)\]""")
    private val REGEX_META_TREINO = Regex("""\s*\[(BIB|HASH):[^\]]*\]""")

    fun nome(observacoes: String): String =
        REGEX_SUB.find(observacoes)?.groupValues?.getOrNull(1)?.trim().orEmpty()

    fun nomeBiSet(observacoes: String): String =
        REGEX_BISET.find(observacoes)?.groupValues?.getOrNull(1)?.trim().orEmpty()

    fun nomeSuperSet(observacoes: String): String =
        REGEX_SUPERSET.find(observacoes)?.groupValues?.getOrNull(1)?.trim().orEmpty()

    private fun lerJsonExercicio(raw: String, tipoPadrao: String): DadosExercicioSecundario? {
        if (raw.isBlank()) return null
        val parsed = runCatching {
            val obj = JSONObject(raw)
            DadosExercicioSecundario(
                tipo = obj.optString("tipo", tipoPadrao),
                nome = obj.optString("nome"),
                series = obj.optString("series", "3"),
                repeticoes = obj.optString("repeticoes", "12"),
                carga = obj.optString("carga"),
                descanso = obj.optString("descanso", "00:00"),
                observacoes = obj.optString("observacoes"),
                videoTipo = obj.optString("videoTipo"),
                videoUrl = obj.optString("videoUrl"),
                videoNome = obj.optString("videoNome")
            )
        }.getOrNull()
        return parsed?.takeIf { it.nome.isNotBlank() }
    }

    private fun jsonExercicio(d: DadosExercicioSecundario): String = JSONObject().apply {
        put("tipo", d.tipo)
        put("nome", d.nome.trim())
        put("series", d.series.trim())
        put("repeticoes", d.repeticoes.trim())
        put("carga", d.carga.trim())
        put("descanso", d.descanso.trim())
        put("observacoes", d.observacoes.trim())
        put("videoTipo", d.videoTipo.trim())
        put("videoUrl", d.videoUrl.trim())
        put("videoNome", d.videoNome.trim())
    }.toString()

    /** 3º exercício do tri-set (tag [TER:{json}]). Só existe junto com um 2º exercício do tipo TRISET. */
    fun obterTerciario(observacoes: String): DadosExercicioSecundario? {
        val sec = obterSecundario(observacoes)
        if (sec == null || sec.tipo != "TRISET") return null
        return lerJsonExercicio(
            REGEX_TER.find(observacoes)?.groupValues?.getOrNull(1)?.trim().orEmpty(),
            "TRISET"
        )?.copy(tipo = "TRISET")
    }

    /** True quando o exercício é um tri-set (2º exercício marcado como TRISET). */
    fun ehTriSet(observacoes: String): Boolean = obterSecundario(observacoes)?.tipo == "TRISET"

    /** "Nome2 + Nome3" do tri-set (só o que já foi escolhido). Vazio se não for tri-set. */
    fun nomeTriSet(observacoes: String): String {
        val sec = obterSecundario(observacoes) ?: return ""
        if (sec.tipo != "TRISET") return ""
        val ter = obterTerciario(observacoes)
        return listOfNotNull(sec.nome.takeIf { it.isNotBlank() }, ter?.nome?.takeIf { it.isNotBlank() })
            .joinToString(" + ")
    }

    fun obterSecundario(observacoes: String): DadosExercicioSecundario? {
        val raw = REGEX_SEC.find(observacoes)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val parsed = lerJsonExercicio(raw, "BISET")
        if (parsed != null) return parsed
        // Fallback legado para tags simples [BISET:nome|url] ou [SUPERSET:nome|url]
        val mBi = Regex("""\[BISET:([^|\]]+)\|?([^\]]*)\]""").find(observacoes)
        if (mBi != null) {
            val u = mBi.groupValues.getOrNull(2)?.trim().orEmpty()
            return DadosExercicioSecundario(
                tipo = "BISET",
                nome = mBi.groupValues[1].trim(),
                videoUrl = u,
                videoTipo = if (u.startsWith("/")) "LOCAL" else if (u.isNotBlank()) "LINK" else ""
            )
        }
        val mSup = Regex("""\[SUPERSET:([^|\]]+)\|?([^\]]*)\]""").find(observacoes)
        if (mSup != null) {
            val u = mSup.groupValues.getOrNull(2)?.trim().orEmpty()
            return DadosExercicioSecundario(
                tipo = "SUPERSET",
                nome = mSup.groupValues[1].trim(),
                videoUrl = u,
                videoTipo = if (u.startsWith("/")) "LOCAL" else if (u.isNotBlank()) "LINK" else ""
            )
        }
        return null
    }

    /**
     * Grava o 2º exercício (bi-set / super-set / tri-set) e, no tri-set, o 3º.
     * Sem o parâmetro [ter] o 3º exercício já gravado é preservado; ele só é mantido se o 2º for do tipo TRISET.
     * Passar [sec] nulo remove todo o vínculo (inclusive o 3º exercício).
     */
    fun salvarSecundario(
        observacoes: String,
        sec: DadosExercicioSecundario?,
        ter: DadosExercicioSecundario? = obterTerciario(observacoes)
    ): String {
        val limpa = observacoes
            .replace(Regex("""\[(BISET|SUPERSET|TRISET|SEC|TER):[^\]]*\]\s*"""), "")
        val tagsRestantes = extrairTagsPreservadas(limpa)
        val textoLimpo = obsParaEdicao(limpa)
        if (sec == null || sec.nome.isBlank()) {
            return combinar(textoLimpo, tagsRestantes).trim()
        }
        val tagPrincipal = "[${sec.tipo}:${sec.nome.trim()}|${sec.videoUrl.trim()}]"
        val tagSec = "[SEC:${jsonExercicio(sec)}]"
        val terValido = ter?.takeIf { sec.tipo == "TRISET" && it.nome.isNotBlank() }
        val tagTer = terValido?.let { "[TER:${jsonExercicio(it.copy(tipo = "TRISET"))}]" }.orEmpty()
        val todasTags = listOf(tagsRestantes, tagPrincipal, tagSec, tagTer)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        return combinar(textoLimpo, todasTags).trim()
    }

    /** Define o 3º exercício do tri-set (o 2º exercício precisa existir e ser do tipo TRISET). */
    fun aplicarTerceiro(
        observacoes: String,
        nomeAlvo: String,
        videoUrl: String,
        seriesPadrao: String = "3",
        repsPadrao: String = "12"
    ): String {
        val sec = obterSecundario(observacoes) ?: return observacoes
        if (sec.tipo != "TRISET") return observacoes
        val tipoVid = when {
            videoUrl.startsWith("/") -> "LOCAL"
            videoUrl.isNotBlank() -> "LINK"
            else -> ""
        }
        return salvarSecundario(
            observacoes,
            sec,
            DadosExercicioSecundario(
                tipo = "TRISET",
                nome = nomeAlvo.trim(),
                series = seriesPadrao,
                repeticoes = repsPadrao,
                videoTipo = tipoVid,
                videoUrl = videoUrl.trim(),
                videoNome = if (videoUrl.isNotBlank()) "Vídeo demonstrativo" else ""
            )
        )
    }
    fun aplicarVinculo(
        observacoes: String,
        modo: ModoVinculoExercicio,
        nomeAlvo: String,
        videoUrl: String,
        seriesPadrao: String = "3",
        repsPadrao: String = "12"
    ): String {
        if (modo == ModoVinculoExercicio.SUBSTITUIR) {
            val semSub = observacoes.replace(Regex("""\[SUB:[^\]]*\]\s*"""), "")
            val tagsRestantes = extrairTagsPreservadas(semSub)
            val textoLimpo = obsParaEdicao(semSub)
            val novaTag = "[SUB:${nomeAlvo.trim()}|${videoUrl.trim()}]"
            val todasTags = listOf(tagsRestantes, novaTag).filter { it.isNotBlank() }.joinToString(" ")
            return combinar(textoLimpo, todasTags).trim()
        }
        val tipoSec = when (modo) {
            ModoVinculoExercicio.BI_SET -> "BISET"
            ModoVinculoExercicio.TRI_SET -> "TRISET"
            else -> "SUPERSET"
        }
        val tipoVid = when {
            videoUrl.startsWith("/") -> "LOCAL"
            videoUrl.isNotBlank() -> "LINK"
            else -> ""
        }
        return salvarSecundario(
            observacoes,
            DadosExercicioSecundario(
                tipo = tipoSec,
                nome = nomeAlvo.trim(),
                series = seriesPadrao,
                repeticoes = repsPadrao,
                videoTipo = tipoVid,
                videoUrl = videoUrl.trim(),
                videoNome = if (videoUrl.isNotBlank()) "Vídeo demonstrativo" else ""
            ),
            ter = null
        )
    }

    fun aplicar(observacoes: String, nomeSubstituto: String, videoUrl: String): String =
        aplicarVinculo(observacoes, ModoVinculoExercicio.SUBSTITUIR, nomeSubstituto, videoUrl)

    fun remover(observacoes: String): String =
        observacoes.replace(Regex("""\[SUB:[^\]]*\]\s*"""), "").trim()

    fun removerBiSet(observacoes: String): String =
        salvarSecundario(observacoes, null)

    fun removerSuperSet(observacoes: String): String =
        salvarSecundario(observacoes, null)

    fun removerTriSet(observacoes: String): String =
        salvarSecundario(observacoes, null)

    fun limparMetadadosTreino(observacoesTreino: String): String =
        observacoesTreino.replace(REGEX_META_TREINO, "").trim()

    fun extrairMetadadosTreino(observacoesTreino: String): String =
        REGEX_META_TREINO.findAll(observacoesTreino).joinToString(" ") { it.value.trim() }

    /** Extrai o ID do programa da biblioteca vinculado ao treino (se existir). */
    fun extrairProgramaBibliotecaId(observacoesTreino: String): String? =
        Regex("""\[BIB:([^\]]+)\]""").find(observacoesTreino)?.groupValues?.getOrNull(1)?.trim()
    fun extrairTagsPreservadas(observacoes: String): String =
        REGEX_TAGS_EXERCICIO.findAll(observacoes).joinToString(" ") { it.value.trim() }

    fun tag(observacoes: String): String = extrairTagsPreservadas(observacoes)

    fun obsSemTag(observacoes: String): String =
        observacoes.replace(REGEX_TAGS_EXERCICIO, "").trim()

    fun obsParaEdicao(observacoes: String): String =
        observacoes.replace(REGEX_TAGS_EXERCICIO, "")

    fun combinar(textoDigitado: String, tagsExistentes: String): String =
        if (tagsExistentes.isBlank()) textoDigitado else "$tagsExistentes $textoDigitado"

    // ------------------------------------------------------------------
    // Descanso x instruções x observação do aluno
    // Tudo continua gravado em `observacoes` (sem mudar o Room v17), mas SEMPRE por estas funções,
    // para que descanso, instruções do professor e observação do aluno nunca se misturem:
    //   [tags] Descanso: 01:00 • instruções do professor • [Obs. Aluno]: texto do aluno
    // ------------------------------------------------------------------
    const val MARCADOR_OBS_ALUNO = "[Obs. Aluno]:"
    private val REGEX_DESCANSO_OBS =
        Regex("""^Descanso:[ \t]*([^•]*?)[ \t]*(?:•\s*(.*))?$""", RegexOption.DOT_MATCHES_ALL)

    /** Descanso prescrito (ex.: "01:00"), ignorando as tags internas. Vazio se não houver. */
    fun descansoDe(observacoes: String): String =
        REGEX_DESCANSO_OBS.find(obsSemTag(observacoes))?.groupValues?.getOrNull(1)?.trim().orEmpty()

    /** Tudo que sobra depois do descanso (instruções + observação do aluno), sem tags. */
    fun restoSemDescanso(observacoes: String): String {
        val limpa = obsSemTag(observacoes)
        val m = REGEX_DESCANSO_OBS.find(limpa)
        val resto = if (m != null) m.groupValues.getOrNull(2).orEmpty() else limpa
        return resto.trim().trimEnd('•', ' ').trim()
    }

    /** Instruções escritas pelo professor (sem descanso e sem a observação do aluno). */
    fun instrucoesDoProfessor(resto: String): String =
        resto.substringBefore(MARCADOR_OBS_ALUNO).trim().trimEnd('•', ' ').trim()

    /** Observação escrita pelo aluno (vazio se não houver). */
    fun obsDoAluno(resto: String): String =
        if (resto.contains(MARCADOR_OBS_ALUNO)) resto.substringAfter(MARCADOR_OBS_ALUNO).trim() else ""

    /** Monta o texto gravado: "Descanso: X • instruções • [Obs. Aluno]: ...". Sem tags. */
    fun montarObs(descanso: String, instrucoes: String, obsAluno: String = ""): String {
        val partes = mutableListOf<String>()
        val d = descanso.trim()
        val i = instrucoes.trim().trimEnd('•', ' ').trim()
        val a = obsAluno.trim()
        // Se não há descanso mas a instrução começa com "Descanso:", mantém um prefixo vazio
        // para o texto do professor não ser confundido com o campo de descanso.
        if (d.isNotBlank() || i.startsWith("Descanso:", ignoreCase = true)) partes.add("Descanso: $d".trimEnd())
        if (i.isNotBlank()) partes.add(i)
        if (a.isNotBlank()) partes.add("$MARCADOR_OBS_ALUNO $a")
        return partes.joinToString(" • ")
    }

}
@Stable
class ReordenacaoState {
    var indice by mutableIntStateOf(-1)
    var deslocamentoY by mutableFloatStateOf(0f)
    var direcao by mutableFloatStateOf(0f)
    val alturas = mutableStateMapOf<Int, Int>()
    val topos = mutableStateMapOf<Int, Float>()
    var topoViewport by mutableFloatStateOf(0f)
    var baseViewport by mutableFloatStateOf(0f)
    val ativo: Boolean get() = indice >= 0
    fun finalizar() {
        indice = -1
        deslocamentoY = 0f
        direcao = 0f
    }
}
fun Modifier.viewportReordenacao(state: ReordenacaoState): Modifier =
    this.onGloballyPositioned { c ->
        val topo = c.positionInWindow().y
        state.topoViewport = topo
        state.baseViewport = topo + c.size.height
    }
fun Modifier.blocoReordenavel(state: ReordenacaoState, index: Int): Modifier =
    this
        .onGloballyPositioned { c ->
            state.alturas[index] = c.size.height
            state.topos[index] = c.positionInWindow().y
        }
        .zIndex(if (state.indice == index) 3f else 0f)
        .graphicsLayer {
            val arrastando = state.indice == index
            translationY = if (arrastando) state.deslocamentoY else 0f
            scaleX = if (arrastando) 1.03f else 1f
            scaleY = if (arrastando) 1.03f else 1f
        }
fun Modifier.alcaReordenar(
    state: ReordenacaoState,
    index: Int,
    haptic: HapticFeedback,
    totalItens: () -> Int,
    espacoEntreBlocosDp: Float = 10f,
    aoTrocar: (de: Int, para: Int) -> Unit
): Modifier = this.pointerInput(Unit) {
    val espaco = espacoEntreBlocosDp.dp.toPx()
    detectDragGestures(
        onDragStart = {
            state.indice = index
            state.deslocamentoY = 0f
            state.direcao = 0f
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        },
        onDragEnd = { state.finalizar() },
        onDragCancel = { state.finalizar() },
        onDrag = { change, dragAmount ->
            change.consume()
            if (state.indice < 0) return@detectDragGestures
            state.deslocamentoY += dragAmount.y
            if (dragAmount.y != 0f) state.direcao = dragAmount.y
            val atual = state.indice
            val total = totalItens()
            if (state.deslocamentoY > 0f && atual < total - 1) {
                val passo = (state.alturas[atual + 1] ?: 0) + espaco
                if (passo > espaco && state.deslocamentoY > passo * 0.6f) {
                    aoTrocar(atual, atual + 1)
                    state.indice = atual + 1
                    state.deslocamentoY -= passo
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            } else if (state.deslocamentoY < 0f && atual > 0) {
                val passo = (state.alturas[atual - 1] ?: 0) + espaco
                if (passo > espaco && state.deslocamentoY < -passo * 0.6f) {
                    aoTrocar(atual, atual - 1)
                    state.indice = atual - 1
                    state.deslocamentoY += passo
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
        }
    )
}
@Composable
fun EfeitoAutoScrollReordenacao(state: ReordenacaoState, scrollState: ScrollState) {
    LaunchedEffect(state.ativo) {
        while (state.ativo) {
            val indice = state.indice
            val topo = (state.topos[indice] ?: 0f) + state.deslocamentoY
            val base = topo + (state.alturas[indice] ?: 0)
            val margem = 90f
            val passo = when {
                state.baseViewport > 0f && state.direcao > 0f && base > state.baseViewport - margem -> 24f
                state.direcao < 0f && topo < state.topoViewport + margem -> -24f
                else -> 0f
            }
            if (passo != 0f) {
                val consumido = scrollState.scrollBy(passo)
                state.deslocamentoY += consumido
            }
            delay(16L)
        }
    }
}
fun <T> MutableList<T>.trocarPosicoes(a: Int, b: Int) {
    if (a !in indices || b !in indices || a == b) return
    val tmp = this[a]
    this[a] = this[b]
    this[b] = tmp
}

fun corFundoBloco(arrastando: Boolean, base: Color, destaque: Color): Color =
    if (arrastando) destaque.copy(alpha = 0.22f).compositeOver(base) else base
fun bordaBloco(arrastando: Boolean, comErro: Boolean, destaque: Color, erro: Color, neutra: Color): BorderStroke =
    when {
        arrastando -> BorderStroke(2.5.dp, destaque)
        comErro -> BorderStroke(1.5.dp, erro)
        else -> BorderStroke(1.dp, neutra)
    }

@Composable
fun CabecalhoBlocoExercicio(
    nome: String,
    substituto: String,
    biSet: String = "",
    superSet: String = "",
    triSet: String = "",
    arrastando: Boolean,
    expandido: Boolean,
    erroNome: Boolean,
    corTextoPrincipal: Color,
    corTextoSecundario: Color,
    corDestaque: Color,
    corErro: Color,
    alca: Modifier,
    menuAberto: Boolean,
    onAbrirMenu: () -> Unit,
    onFecharMenu: () -> Unit,
    onClickNome: () -> Unit,
    onSubstituir: () -> Unit,
    onRemoverSubstituicao: () -> Unit,
    onBiSet: () -> Unit = {},
    onRemoverBiSet: () -> Unit = {},
    onSuperSet: () -> Unit = {},
    onRemoverSuperSet: () -> Unit = {},
    onTriSet: () -> Unit = {},
    onRemoverTriSet: () -> Unit = {},
    onExcluir: () -> Unit,
    onAlternarExpandir: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 40.dp, height = 48.dp)
                .then(alca),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.DragHandle,
                contentDescription = "Segure e arraste para reordenar",
                tint = if (arrastando) corDestaque else corTextoSecundario,
                modifier = Modifier.size(26.dp)
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onClickNome)
                .padding(vertical = 4.dp)
        ) {
            Text(
                text = nome.ifBlank { "Selecionar exercício *" },
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = when {
                    arrastando -> corDestaque
                    erroNome -> corErro
                    else -> corTextoPrincipal
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (biSet.isNotBlank()) {
                Text(
                    text = "⊕ Bi-set: + $biSet",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF2E7D32),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (superSet.isNotBlank()) {
                Text(
                    text = "⚡ Super-set: + $superSet",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFD97706),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (triSet.isNotBlank()) {
                Text(
                    text = "▤ Tri-set: + $triSet",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF7C3AED),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (substituto.isNotBlank()) {
                Text(
                    text = "⇄ Opção substituta: $substituto",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = corDestaque,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Box {
            IconButton(onClick = onAbrirMenu, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = Icons.Default.MoreHoriz,
                    contentDescription = "Mais opções",
                    tint = corTextoSecundario
                )
            }
            DropdownMenu(expanded = menuAberto, onDismissRequest = onFecharMenu) {
                DropdownMenuItem(
                    text = { Text("Bi-set (mesmo grupo)") },
                    leadingIcon = { Icon(Icons.Default.AddLink, contentDescription = null, tint = Color(0xFF2E7D32)) },
                    onClick = {
                        onFecharMenu()
                        onBiSet()
                    }
                )
                if (biSet.isNotBlank()) {
                    DropdownMenuItem(
                        text = { Text("Remover Bi-set") },
                        onClick = {
                            onFecharMenu()
                            onRemoverBiSet()
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Super-set (qualquer grupo)") },
                    leadingIcon = { Icon(Icons.Default.Link, contentDescription = null, tint = Color(0xFFD97706)) },
                    onClick = {
                        onFecharMenu()
                        onSuperSet()
                    }
                )
                if (superSet.isNotBlank()) {
                    DropdownMenuItem(
                        text = { Text("Remover Super-set") },
                        onClick = {
                            onFecharMenu()
                            onRemoverSuperSet()
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Tri-set (3 exercícios variados)") },
                    leadingIcon = { Icon(Icons.Default.Link, contentDescription = null, tint = Color(0xFF7C3AED)) },
                    onClick = {
                        onFecharMenu()
                        onTriSet()
                    }
                )
                if (triSet.isNotBlank()) {
                    DropdownMenuItem(
                        text = { Text("Remover Tri-set") },
                        onClick = {
                            onFecharMenu()
                            onRemoverTriSet()
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Substituir exercício") },
                    leadingIcon = { Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = corDestaque) },
                    onClick = {
                        onFecharMenu()
                        onSubstituir()
                    }
                )
                if (substituto.isNotBlank()) {
                    DropdownMenuItem(
                        text = { Text("Remover substituição") },
                        onClick = {
                            onFecharMenu()
                            onRemoverSubstituicao()
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Excluir exercício", color = corErro) },
                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = corErro) },
                    onClick = {
                        onFecharMenu()
                        onExcluir()
                    }
                )
            }
        }
        IconButton(onClick = onAlternarExpandir, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = if (expandido) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = if (expandido) "Recolher" else "Expandir",
                tint = corDestaque
            )
        }
    }
}
@Composable
fun DialogoSubstituirExercicio(
    nomeOriginal: String,
    modo: ModoVinculoExercicio = ModoVinculoExercicio.SUBSTITUIR,
    etapaTriSet: Int = 2,
    onEscolher: (ItemCatalogoExercicio) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val catalogo = remember { CatalogoExerciciosStorage.listarTodosItens(context) }
    val itemOriginal = remember(nomeOriginal, catalogo) {
        catalogo.firstOrNull { it.nome.trim().equals(nomeOriginal.trim(), ignoreCase = true) }
    }
    val filtrarMesmaCategoria = modo == ModoVinculoExercicio.SUBSTITUIR || modo == ModoVinculoExercicio.BI_SET
    val categoria = if (filtrarMesmaCategoria) itemOriginal?.grupo?.takeIf { it.isNotBlank() } else null
    var busca by remember { mutableStateOf("") }
    val opcoes = remember(catalogo, categoria, nomeOriginal, busca) {
        catalogo.filter { item ->
            !item.nome.trim().equals(nomeOriginal.trim(), ignoreCase = true) &&
                    (categoria == null || item.grupo.equals(categoria, ignoreCase = true)) &&
                    (busca.isBlank() || item.nome.contains(busca.trim(), ignoreCase = true))
        }
    }
    val tituloDialogo = when (modo) {
        ModoVinculoExercicio.SUBSTITUIR -> "Substituir: ${nomeOriginal.ifBlank { "exercício" }}"
        ModoVinculoExercicio.BI_SET -> "Bi-set com: ${nomeOriginal.ifBlank { "exercício" }}"
        ModoVinculoExercicio.SUPER_SET -> "Super-set com: ${nomeOriginal.ifBlank { "exercício" }}"
        ModoVinculoExercicio.TRI_SET -> "Tri-set com: ${nomeOriginal.ifBlank { "exercício" }} (${etapaTriSet}º exercício)"
    }
    val subtituloDialogo = when {
        modo == ModoVinculoExercicio.TRI_SET ->
            "Tri-set: escolha o ${etapaTriSet}º exercício (de 3). Pode ser de qualquer grupo muscular; os três são feitos em sequência."
        modo == ModoVinculoExercicio.SUPER_SET ->
            "Selecione qualquer exercício do catálogo para combinar em Super-set sem intervalo."
        categoria != null && modo == ModoVinculoExercicio.BI_SET ->
            "Sugerindo exercícios do mesmo grupo muscular ($categoria) para realizar em sequência."
        categoria != null ->
            "Opções da mesma categoria ($categoria). O aluno poderá escolher entre o exercício original e o substituto."
        else ->
            "Mostrando todo o catálogo de exercícios."
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = tituloDialogo,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = subtituloDialogo,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = busca,
                    onValueChange = { busca = it },
                    label = { Text("Buscar exercício") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (opcoes.isEmpty()) {
                    Text(
                        text = "Nenhum outro exercício encontrado.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(opcoes, key = { it.nome }) { opcao ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onEscolher(opcao) },
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                    Text(
                                        text = opcao.nome,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = opcao.grupo,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fechar") }
        }
    )
}

/**
 * Quadrado de edição de um exercício conjugado (usado para o 3º exercício do tri-set),
 * com os mesmos campos do 2º exercício do bi-set / super-set.
 */
@Composable
fun CardExercicioConjugadoEditor(
    titulo: String,
    corTitulo: Color,
    dados: DadosExercicioSecundario,
    rotuloNome: String,
    onAlterar: (DadosExercicioSecundario) -> Unit
) {
    val context = LocalContext.current
    var videoPreview by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = titulo,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = corTitulo
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = dados.series,
                onValueChange = { onAlterar(dados.copy(series = it)) },
                label = { Text("Séries", fontSize = 10.sp) },
                singleLine = true,
                modifier = Modifier.weight(0.85f)
            )
            OutlinedTextField(
                value = dados.repeticoes,
                onValueChange = { onAlterar(dados.copy(repeticoes = it)) },
                label = { Text("Reps", fontSize = 10.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = dados.carga,
                onValueChange = { onAlterar(dados.copy(carga = it)) },
                label = { Text("Carga", fontSize = 10.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            CampoDescansoFormatado(
                valor = dados.descanso,
                onValorChange = { onAlterar(dados.copy(descanso = it)) },
                modifier = Modifier.weight(1.15f)
            )
        }
        OutlinedTextField(
            value = dados.nome,
            onValueChange = { onAlterar(dados.copy(nome = it)) },
            label = { Text(rotuloNome) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = dados.observacoes,
            onValueChange = { onAlterar(dados.copy(observacoes = it)) },
            label = { Text("Observações da atividade") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = dados.videoUrl,
            onValueChange = { url ->
                onAlterar(
                    dados.copy(
                        videoUrl = url,
                        videoTipo = if (url.isBlank()) "" else if (url.startsWith("/")) "LOCAL" else "LINK"
                    )
                )
            },
            label = { Text("URL do vídeo (YouTube)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        val urlPreview = dados.videoUrl.ifBlank {
            CatalogoExerciciosStorage.videoDoCatalogo(context, dados.nome)
        }
        if (urlPreview.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            CardPreviewVideoExercicio(
                tituloExercicio = dados.nome.ifBlank { titulo },
                videoUrl = urlPreview,
                videoTipo = dados.videoTipo.ifBlank {
                    if (urlPreview.startsWith("/")) "LOCAL" else "LINK"
                },
                modifier = Modifier
                    .width(96.dp)
                    .height(72.dp),
                onAbrirPlayer = {
                    videoPreview = Triple(
                        dados.nome.ifBlank { titulo },
                        urlPreview,
                        dados.videoTipo.ifBlank {
                            if (urlPreview.startsWith("/")) "LOCAL" else "LINK"
                        }
                    )
                }
            )
        }
    }
    videoPreview?.let { (tituloVid, urlVid, tipoVid) ->
        DialogoPlayerVideoExercicio(
            tituloExercicio = tituloVid,
            videoUrl = urlVid,
            videoTipo = tipoVid,
            onFechar = { videoPreview = null }
        )
    }
}
