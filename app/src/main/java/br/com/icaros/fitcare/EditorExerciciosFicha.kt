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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

/**
 * Utilitários para a "opção substituta" do exercício.
 * A substituição é guardada no campo de observações no formato: [SUB:Nome do exercício|urlDoVideo]
 * (o mesmo formato lido pela tela do aluno em TelaAreaAluno).
 */
object SubstituicaoExercicio {
    private val REGEX_TAG_COMPLETA = Regex("""\[SUB:[^\]]*\]""")
    private val REGEX_TAG_COM_ESPACO = Regex("""\[SUB:[^\]]*\] ?""")
    private val REGEX_NOME = Regex("""\[SUB:([^|\]]*)""")

    /** Nome do exercício substituto (vazio se não houver). */
    fun nome(observacoes: String): String =
        REGEX_NOME.find(observacoes)?.groupValues?.getOrNull(1)?.trim().orEmpty()

    /** Tag [SUB:...] atual (vazia se não houver). */
    fun tag(observacoes: String): String =
        REGEX_TAG_COMPLETA.find(observacoes)?.value.orEmpty()

    /** Observação sem a tag e sem espaços extras (para exibição somente leitura). */
    fun obsSemTag(observacoes: String): String =
        observacoes.replace(Regex("""\s*\[SUB:[^\]]*\]"""), "").trim()

    /**
     * Observação sem a tag, SEM trim — usada no campo de texto editável,
     * para que o professor/aluno consiga digitar espaços normalmente.
     */
    fun obsParaEdicao(observacoes: String): String =
        observacoes.replace(REGEX_TAG_COM_ESPACO, "")

    /** Junta o texto digitado com a tag existente (tag sempre no início). */
    fun combinar(textoDigitado: String, tagExistente: String): String =
        if (tagExistente.isBlank()) textoDigitado else "$tagExistente $textoDigitado"

    /** Aplica (ou troca) o exercício substituto. */
    fun aplicar(observacoes: String, nomeSubstituto: String, videoUrl: String): String {
        val tagNova = "[SUB:${nomeSubstituto.trim()}|${videoUrl.trim()}]"
        return combinar(obsParaEdicao(observacoes), tagNova).trim()
    }

    /** Remove a substituição. */
    fun remover(observacoes: String): String = obsSemTag(observacoes)
}

/** Estado compartilhado da reordenação por arraste (alça ≡ / DragHandle). */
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

/** Marca a área rolável para o auto-scroll durante o arraste. */
fun Modifier.viewportReordenacao(state: ReordenacaoState): Modifier =
    this.onGloballyPositioned { c ->
        val topo = c.positionInWindow().y
        state.topoViewport = topo
        state.baseViewport = topo + c.size.height
    }

/** Aplica ao bloco do exercício: medição, elevação e movimento enquanto é arrastado. */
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

/**
 * Alça de reordenação: o arraste começa na hora ao tocar e arrastar o ícone,
 * e o bloco inteiro sobe/desce junto com o dedo, trocando de posição conforme passa pelos vizinhos.
 */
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

/** Rola a tela automaticamente quando o bloco arrastado chega perto da borda superior/inferior. */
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
                // mantém o bloco "grudado" no dedo enquanto o conteúdo rola
                state.deslocamentoY += consumido
            }
            delay(16L)
        }
    }
}

/** Troca duas posições numa lista mutável. */
fun <T> MutableList<T>.trocarPosicoes(a: Int, b: Int) {
    if (a !in indices || b !in indices || a == b) return
    val tmp = this[a]
    this[a] = this[b]
    this[b] = tmp
}

/** Cor de fundo do bloco: destaca o bloco INTEIRO enquanto está sendo movido. */
fun corFundoBloco(arrastando: Boolean, base: Color, destaque: Color): Color =
    if (arrastando) destaque.copy(alpha = 0.22f).compositeOver(base) else base

/** Borda do bloco: azul grossa ao arrastar, vermelha com erro, discreta no resto. */
fun bordaBloco(arrastando: Boolean, comErro: Boolean, destaque: Color, erro: Color, neutra: Color): BorderStroke =
    when {
        arrastando -> BorderStroke(2.5.dp, destaque)
        comErro -> BorderStroke(1.5.dp, erro)
        else -> BorderStroke(1.dp, neutra)
    }

/**
 * Linha compacta no estilo MFIT:  [ ≡ ]  Nome do exercício  [ ••• ]  [ ⌄ ]
 * Os campos de séries/reps/carga/descanso só aparecem quando o ⌄ é aberto.
 */
@Composable
fun CabecalhoBlocoExercicio(
    nome: String,
    substituto: String,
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
                contentDescription = if (expandido) "Recolher" else "Séries, repetições, carga e descanso",
                tint = corDestaque
            )
        }
    }
}

/**
 * Diálogo de substituição: lista SOMENTE exercícios da mesma categoria (grupo muscular)
 * do exercício original, conforme o catálogo.
 */
@Composable
fun DialogoSubstituirExercicio(
    nomeOriginal: String,
    onEscolher: (ItemCatalogoExercicio) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val catalogo = remember { CatalogoExerciciosStorage.listarTodosItens(context) }
    val itemOriginal = remember(nomeOriginal, catalogo) {
        catalogo.firstOrNull { it.nome.trim().equals(nomeOriginal.trim(), ignoreCase = true) }
    }
    val categoria = itemOriginal?.grupo?.takeIf { it.isNotBlank() }
    var busca by remember { mutableStateOf("") }
    val opcoes = remember(catalogo, categoria, nomeOriginal, busca) {
        catalogo.filter { item ->
            !item.nome.trim().equals(nomeOriginal.trim(), ignoreCase = true) &&
                    (categoria == null || item.grupo.equals(categoria, ignoreCase = true)) &&
                    (busca.isBlank() || item.nome.contains(busca.trim(), ignoreCase = true))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Substituir: ${nomeOriginal.ifBlank { "exercício" }}",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (categoria != null) {
                        "Opções da mesma categoria ($categoria). O aluno poderá escolher entre o exercício original e o substituto."
                    } else {
                        "Este exercício não está no catálogo, então não há categoria definida. Mostrando todo o catálogo."
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = busca,
                    onValueChange = { busca = it },
                    label = { Text("Buscar") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (opcoes.isEmpty()) {
                    Text(
                        text = "Nenhum outro exercício encontrado nesta categoria.",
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
