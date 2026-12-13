package br.com.icaros.fitcare

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import kotlinx.coroutines.delay
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.widget.FrameLayout
import android.webkit.WebResourceError
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

fun extrairIdVideoYoutube(url: String): String? {
    val uri = runCatching { Uri.parse(Uri.decode(url.trim())) }.getOrNull() ?: return null
    val host = uri.host?.lowercase().orEmpty()
    val ehYoutube = host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")
    if (!ehYoutube) return null

    val segmentos = uri.pathSegments
    val idBruto = when {
        host == "youtu.be" -> segmentos.firstOrNull()
        segmentos.size >= 2 && segmentos[0] in listOf("shorts", "embed", "v") -> segmentos[1]
        uri.path == "/watch" -> uri.getQueryParameter("v")
        else -> null
    }
    return idBruto
        ?.takeIf { it.matches(Regex("^[a-zA-Z0-9_-]{11}$")) }
}

@Composable
fun CardPreviewVideoExercicio(
    tituloExercicio: String,
    videoUrl: String,
    videoTipo: String = "LINK",
    modifier: Modifier = Modifier
        .width(96.dp)
        .height(128.dp),
    onAbrirPlayer: () -> Unit
) {
    val videoId = remember(videoUrl) { extrairIdVideoYoutube(videoUrl) }

    val thumbnailBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = videoUrl,
        key2 = videoTipo,
        key3 = videoId
    ) {
        value = withContext(Dispatchers.IO) {
            try {
                if (videoTipo == "LOCAL" || videoUrl.startsWith("/")) {
                    val arquivo = File(videoUrl)
                    if (arquivo.exists()) {
                        val retriever = MediaMetadataRetriever()
                        retriever.setDataSource(arquivo.absolutePath)
                        val frame = retriever.getFrameAtTime(1_000_000L)
                        retriever.release()
                        frame
                    } else null
                } else if (videoId != null) {
                    val candidatos = listOf("0.jpg", "hqdefault.jpg", "mqdefault.jpg").map { arquivoImg ->
                        Uri.Builder()
                            .scheme("https")
                            .authority("i" + ".ytimg.com")
                            .appendPath("vi")
                            .appendPath(videoId)
                            .appendPath(arquivoImg)
                            .build()
                            .toString()
                    }
                    var bmpEncontrado: Bitmap? = null
                    for (urlCand in candidatos) {
                        try {
                            val conn = (URL(urlCand).openConnection() as HttpURLConnection).apply {
                                connectTimeout = 5000
                                readTimeout = 5000
                                setRequestProperty("User-Agent", "Mozilla/5.0 (Android)")
                                doInput = true
                                connect()
                            }
                            if (conn.responseCode == 200) {
                                conn.inputStream.use { stream ->
                                    val decoded = BitmapFactory.decodeStream(stream)
                                    if (decoded != null && decoded.width > 120) {
                                        bmpEncontrado = decoded
                                    }
                                }
                            }
                            conn.disconnect()
                            if (bmpEncontrado != null) break
                        } catch (_: Exception) {
                        }
                    }
                    bmpEncontrado
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0E1B2A))
            .clickable { onAbrirPlayer() },
        contentAlignment = Alignment.Center
    ) {
        if (thumbnailBitmap != null) {
            Image(
                bitmap = thumbnailBitmap!!.asImageBitmap(),
                contentDescription = "Preview $tituloExercicio",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(Color.White.copy(alpha = 0.88f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "▶",
                    color = Color(0xFF002B5C),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun AbrirNoNavegador(
    mensagem: String,
    videoUrl: String,
    onFechar: () -> Unit
) {
    val context = LocalContext.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(16.dp)
    ) {
        Text(
            text = mensagem,
            color = Color.White,
            fontSize = 13.sp
        )
        TextButton(
            onClick = {
                runCatching {
                    val uri = Uri.parse(videoUrl.trim())
                    if (uri.scheme == "http" || uri.scheme == "https") {
                        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                    }
                }
                onFechar()
            }
        ) {
            Text("Abrir no navegador externo", color = Color(0xFF7AB8F5))
        }
    }
}

/**
 * Ponte JS -> Kotlin: o player embutido do YouTube avisa quando o vídeo não pode ser
 * reproduzido de forma embutida (embed bloqueado pelo dono, sem rede etc.).
 */
private class PontePlayerYoutube(private val aoErro: () -> Unit) {
    @JavascriptInterface
    fun erro(@Suppress("UNUSED_PARAMETER") codigo: String) {
        Handler(Looper.getMainLooper()).post { aoErro() }
    }
}

private fun htmlPlayerYoutubeTelaCheia(videoId: String): String = """
<!DOCTYPE html><html><head>
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>
html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden}
#p{position:absolute;top:0;left:0;width:100%;height:100%;border:0}
iframe{position:absolute;top:0;left:0;width:100%;height:100%;border:0}
</style></head><body>
<div id="p"></div>
<script>
var pronto=false;
setTimeout(function(){ if(!pronto && window.FitCare){ FitCare.erro('timeout'); } }, 12000);
function onYouTubeIframeAPIReady(){
  try {
    new YT.Player('p',{
      width:'100%', height:'100%', videoId:'$videoId',
      host:'https://www.youtube.com',
      playerVars:{
        autoplay:1, playsinline:1, rel:0, modestbranding:1, fs:1, controls:1,
        iv_load_policy:3, enablejsapi:1, origin: window.location.origin || 'https://www.youtube.com'
      },
      events:{
        onReady:function(e){ pronto=true; try{ e.target.playVideo(); }catch(x){} },
        onStateChange:function(e){ if(e.data===0){ try{ e.target.seekTo(0); e.target.playVideo(); }catch(x){} } },
        onError:function(e){ if(window.FitCare){ FitCare.erro(String(e.data)); } }
      }
    });
  } catch(err) {
    if(window.FitCare){ FitCare.erro('init'); }
  }
}
</script>
<script src="https://www.youtube.com/iframe_api"></script>
</body></html>
"""

/** Limpeza forte — só para Shorts (vertical), onde já funciona. */
private const val JS_LIMPAR_SHORTS = """
(function(){
  try {
    var s = document.createElement('style');
    s.id = 'fitcare-only-video';
    s.textContent = [
      'html,body{margin:0!important;padding:0!important;width:100%!important;height:100%!important;',
      'background:#000!important;overflow:hidden!important;}',
      'ytd-masthead,#masthead-container,#guide,#secondary,#comments,ytd-comments,#related,',
      '#chat,#subscribe-button,#owner,#meta,#info,#top-row,#bottom-row,#header,#page-header,',
      '.ytp-pause-overlay,.ytp-ce-element,.ytp-endscreen-content,ytd-merch-shelf-renderer,',
      'tp-yt-app-drawer,#guide-button,#search,ytd-mini-guide-renderer,#chips,',
      '#navigation-button-up,#navigation-button-down,#metapanel,#metadata-container,',
      '#masthead-logo,#logo,#buttons,#end,.reel-video-in-sequence-thumbnail,ytd-reel-shelf-renderer',
      '{display:none!important;visibility:hidden!important;height:0!important;max-height:0!important;',
      'overflow:hidden!important;opacity:0!important;}',
      '#content,#page-manager,#player,#movie_player,.html5-video-player,ytd-player,',
      '#shorts-player,#player-container-id,#shorts-container,ytd-reel-video-renderer,',
      '.html5-video-container,video,.html5-main-video',
      '{margin:0!important;padding:0!important;width:100%!important;height:100%!important;',
      'max-width:100%!important;max-height:100%!important;background:#000!important;}',
      'video,.html5-main-video{object-fit:contain!important;object-position:center center!important;}'
    ].join('');
    if(!document.getElementById('fitcare-only-video')){
      (document.head||document.documentElement).appendChild(s);
    }
    var v = document.querySelector('video');
    if(v){ try{ v.setAttribute('playsinline','true'); v.play(); }catch(e){} }
  } catch(e) {}
})();
"""

/**
 * Detecta, depois de carregada a página de embed, se o YouTube mostrou erro no player
 * (embed bloqueado pelo dono etc.) e avisa o Kotlin para cair no fallback.
 */
private const val JS_DETECTAR_ERRO_EMBED = """
(function(){
  var n=0;
  var t=setInterval(function(){
    n++;
    var v=document.querySelector('video');
    if(v && !v.loop){ v.loop=true; }
    var e=document.querySelector('.ytp-error');
    if(e && e.offsetParent!==null){ clearInterval(t); if(window.FitCare){ FitCare.erro('embed'); } }
    else if(n>=8){ clearInterval(t); }
  },1000);
})();
"""

/**
 * Embed horizontal: o player do YouTube deixa o <video> com altura 0 dentro do WebView
 * (largura ok, altura 0 => só áudio). Percentual não resolve (pai com altura 0), então força
 * tamanho em PIXELS (innerWidth x innerHeight) no vídeo e em todos os ancestrais, reaplicando
 * por alguns segundos porque o player reescreve o estilo.
 */
private const val JS_AJUSTAR_VIDEO_EMBED = """
(function(){
  if(window.__fcFix){ return; }
  window.__fcFix = true;
  function aplicar(){
    try {
      var w = window.innerWidth, h = window.innerHeight;
      if(!w || !h){ return; }
      var v = document.querySelector('video');
      if(!v){ return; }
      var html = document.documentElement, body = document.body;
      html.style.setProperty('height', h+'px', 'important');
      html.style.setProperty('width', w+'px', 'important');
      body.style.setProperty('height', h+'px', 'important');
      body.style.setProperty('width', w+'px', 'important');
      body.style.setProperty('margin', '0', 'important');
      body.style.setProperty('overflow', 'hidden', 'important');
      body.style.setProperty('background', '#000', 'important');
      var e = v.parentElement;
      while(e && e !== body && e !== html){
        e.style.setProperty('width', w+'px', 'important');
        e.style.setProperty('height', h+'px', 'important');
        e = e.parentElement;
      }
      v.style.setProperty('position', 'absolute', 'important');
      v.style.setProperty('left', '0px', 'important');
      v.style.setProperty('top', '0px', 'important');
      v.style.setProperty('width', w+'px', 'important');
      v.style.setProperty('height', h+'px', 'important');
      v.style.setProperty('object-fit', 'contain', 'important');
    } catch(e) {}
  }
  aplicar();
  var n = 0;
  var t = setInterval(function(){ n++; aplicar(); if(n >= 50){ clearInterval(t); } }, 300);
  window.addEventListener('resize', aplicar);
})();
"""

/** DIAGNÓSTICO TEMPORÁRIO: reporta no logcat (tag FitCareVideo) o estado do <video>. */
private const val JS_DIAGNOSTICO_VIDEO = """
(function(){
  function rep(tag){
    try{
      var v=document.querySelector('video');
      if(!v){ console.log('FCV '+tag+' sem <video>'); return; }
      var r=v.getBoundingClientRect(), cs=getComputedStyle(v);
      var q=v.getVideoPlaybackQuality?v.getVideoPlaybackQuality():{};
      console.log('FCV '+tag+' '+JSON.stringify({
        vw:v.videoWidth, vh:v.videoHeight, ready:v.readyState, paused:v.paused, t:v.currentTime,
        rect:[r.x|0,r.y|0,r.width|0,r.height|0], disp:cs.display, vis:cs.visibility, op:cs.opacity,
        total:q.totalVideoFrames, dropped:q.droppedVideoFrames, corrupt:q.corruptedVideoFrames,
        err:(v.error?v.error.code:null), win:[innerWidth,innerHeight], dpr:devicePixelRatio,
        fix:!!window.__fcFix, vstyle:v.getAttribute('style')
      }));
      var chain=[], e=v.parentElement, i=0;
      while(e && i<8){
        var b=e.getBoundingClientRect(), c=getComputedStyle(e);
        chain.push((e.tagName||'')+'#'+(e.id||'')+'.'+String(e.className||'').split(' ').slice(0,2).join('.')+
          ' ['+(b.width|0)+'x'+(b.height|0)+'] pos='+c.position+' disp='+c.display);
        e=e.parentElement; i++;
      }
      console.log('FCV '+tag+' pais: '+chain.join(' < '));
    }catch(e){ console.log('FCV erro '+e); }
  }
  setTimeout(function(){rep('2s')},2000);
  setTimeout(function(){rep('5s')},5000);
  setTimeout(function(){rep('9s')},9000);
})();
"""

/**
 * Player de vídeo do exercício em modal (não tela cheia).
 * - Shorts/Reels (vertical): m.youtube.com/shorts + limpeza (inalterado, já funciona)
 * - Vídeo horizontal: iframe embed limpo 16:9 (sem CSS agressivo que gerava tela preta)
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DialogoPlayerVideoExercicio(
    tituloExercicio: String,
    videoUrl: String,
    videoTipo: String = "LINK",
    onFechar: () -> Unit
) {
    val contextoApp = LocalContext.current
    val videoId = remember(videoUrl) { extrairIdVideoYoutube(videoUrl) }
    val ehArquivoLocal = videoId == null && (
            videoTipo == "LOCAL" ||
                    videoUrl.startsWith("/") ||
                    videoUrl.endsWith(".mp4", true) ||
                    videoUrl.endsWith(".mov", true) ||
                    videoUrl.endsWith(".webm", true)
            )

    val ehShort = remember(videoUrl) {
        videoUrl.contains("/shorts/", ignoreCase = true) ||
            videoUrl.contains("youtube.com/shorts", ignoreCase = true)
    }

    val urlShorts = remember(videoId) {
        if (videoId != null) "https://m.youtube.com/shorts/$videoId" else ""
    }
    // Fallback horizontal se o embed bloquear (erro 152)
    val urlWatchMobile = remember(videoId) {
        if (videoId != null) "https://m.youtube.com/watch?v=$videoId" else ""
    }

    var falhou by remember(videoId) { mutableStateOf(false) }
    // Shorts: página shorts. Horizontal: começa no iframe; só vai para watch se embed falhar.
    var modoWatchFallback by remember(videoId) { mutableStateOf(false) }
    var webViewAtual by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewAtual?.apply {
                    stopLoading()
                    loadUrl("about:blank")
                    destroy()
                }
            }
            webViewAtual = null
        }
    }

    Dialog(
        onDismissRequest = onFechar,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(onClick = onFechar),
            contentAlignment = Alignment.Center
        ) {
            val larguraCard = if (ehShort) 0.78f else 0.94f
            val proporcaoVideo = if (ehShort) (9f / 16f) else (16f / 9f)

            Column(
                modifier = Modifier
                    .fillMaxWidth(larguraCard)
                    .wrapContentHeight()
                    // Sem .clip(): clip arredondado em volta do WebView faz a camada do vídeo sumir
                    // (só áudio). O fundo arredondado é suficiente.
                    .background(Color(0xFF121212), RoundedCornerShape(16.dp))
                    .clickable(enabled = false, onClick = {}),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tituloExercicio,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onFechar) {
                        Text("Fechar vídeo", color = Color(0xFF7AB8F5), fontWeight = FontWeight.Bold)
                    }
                }

                val videoModifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(proporcaoVideo)
                    .background(Color.Black)

                when {
                    ehArquivoLocal -> {
                        AndroidView(
                            modifier = videoModifier,
                            factory = { ctx ->
                                FrameLayout(ctx).apply {
                                    val video = VideoView(ctx).apply {
                                        val controller = MediaController(ctx)
                                        controller.setAnchorView(this)
                                        setMediaController(controller)
                                        if (videoUrl.startsWith("/")) {
                                            setVideoPath(videoUrl)
                                        } else {
                                            setVideoURI(Uri.parse(videoUrl))
                                        }
                                        setOnPreparedListener { mp ->
                                            mp.isLooping = true
                                            start()
                                        }
                                    }
                                    addView(
                                        video,
                                        FrameLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            Gravity.CENTER
                                        )
                                    )
                                }
                            }
                        )
                    }

                    videoId != null -> {
                        if (falhou) {
                            Box(
                                modifier = videoModifier.padding(12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                AbrirNoNavegador(
                                    mensagem = "Não foi possível carregar o vídeo aqui.",
                                    videoUrl = videoUrl,
                                    onFechar = onFechar
                                )
                            }
                        } else {
                            key(ehShort, modoWatchFallback) {
                                AndroidView(
                                    modifier = videoModifier,
                                    factory = { ctx ->
                                        WebView(ctx).apply {
                                            webViewAtual = this
                                            setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
                                            setBackgroundColor(android.graphics.Color.BLACK)
                                            scrollBarStyle = android.view.View.SCROLLBARS_OUTSIDE_OVERLAY
                                            setInitialScale(100)
                                            settings.javaScriptEnabled = true
                                            settings.domStorageEnabled = true
                                            settings.databaseEnabled = true
                                            settings.loadWithOverviewMode = true
                                            settings.useWideViewPort = true
                                            settings.mediaPlaybackRequiresUserGesture = false
                                            settings.allowContentAccess = true
                                            settings.allowFileAccess = false
                                            settings.userAgentString =
                                                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36"
                                            webChromeClient = object : WebChromeClient() {
                                                override fun onConsoleMessage(m: android.webkit.ConsoleMessage?): Boolean {
                                                    val t = m?.message().orEmpty()
                                                    if (t.startsWith("FCV")) android.util.Log.d("FitCareVideo", t)
                                                    return super.onConsoleMessage(m)
                                                }
                                            }
                                            if (0 != (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)) {
                                                WebView.setWebContentsDebuggingEnabled(true)
                                            }
                                            addJavascriptInterface(
                                                PontePlayerYoutube {
                                                    // Horizontal: embed bloqueado -> tenta watch mobile (sem CSS agressivo)
                                                    if (!ehShort && !modoWatchFallback) {
                                                        modoWatchFallback = true
                                                    }
                                                },
                                                "FitCare"
                                            )
                                            webViewClient = object : WebViewClient() {
                                                override fun shouldOverrideUrlLoading(
                                                    view: WebView?,
                                                    request: WebResourceRequest?
                                                ): Boolean {
                                                    val hostReq = request?.url?.host?.lowercase().orEmpty()
                                                    val permitido = hostReq == "youtube.com" ||
                                                            hostReq.endsWith(".youtube.com") ||
                                                            hostReq == "youtu.be" ||
                                                            hostReq == "m.youtube.com" ||
                                                            hostReq.endsWith(".googlevideo.com") ||
                                                            hostReq.endsWith(".ytimg.com") ||
                                                            hostReq.endsWith(".google.com")
                                                    return !permitido
                                                }

                                                override fun onPageFinished(view: WebView?, url: String?) {
                                                    super.onPageFinished(view, url)
                                                    if (view == null) return
                                                    android.util.Log.d(
                                                        "FitCareVideo",
                                                        "url=$url hwAccel=${view.isHardwareAccelerated} layer=${view.layerType} " +
                                                            "short=$ehShort fallback=$modoWatchFallback sdk=${android.os.Build.VERSION.SDK_INT} " +
                                                            "webview=" + (if (android.os.Build.VERSION.SDK_INT >= 26) WebView.getCurrentWebViewPackage()?.versionName else "?")
                                                    )
                                                    view.evaluateJavascript(JS_DIAGNOSTICO_VIDEO, null)
                                                    if (!ehShort && !modoWatchFallback) {
                                                        view.evaluateJavascript(JS_DETECTAR_ERRO_EMBED, null)
                                                        view.evaluateJavascript(JS_AJUSTAR_VIDEO_EMBED, null)
                                                        longArrayOf(500, 1500, 3000).forEach { atraso ->
                                                            view.postDelayed({
                                                                runCatching {
                                                                    view.evaluateJavascript(JS_AJUSTAR_VIDEO_EMBED, null)
                                                                }
                                                            }, atraso)
                                                        }
                                                    }
                                                    // Limpeza forte só nos Shorts (vertical)
                                                    if (ehShort) {
                                                        view.evaluateJavascript(JS_LIMPAR_SHORTS, null)
                                                        view.postDelayed({
                                                            runCatching {
                                                                view.evaluateJavascript(JS_LIMPAR_SHORTS, null)
                                                            }
                                                        }, 700)
                                                        view.postDelayed({
                                                            runCatching {
                                                                view.evaluateJavascript(JS_LIMPAR_SHORTS, null)
                                                            }
                                                        }, 1800)
                                                    }
                                                }

                                                override fun onReceivedError(
                                                    view: WebView?,
                                                    request: WebResourceRequest?,
                                                    error: WebResourceError?
                                                ) {
                                                    if (request?.isForMainFrame != true) return
                                                    if (ehShort) return // não mexe no vertical
                                                    if (!modoWatchFallback) {
                                                        modoWatchFallback = true
                                                    }
                                                }
                                            }
                                            val headers = mapOf(
                                                "Referer" to "https://www.youtube.com/",
                                                "Accept-Language" to "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7"
                                            )
                                            when {
                                                ehShort -> {
                                                    // Vertical: inalterado
                                                    loadUrl(urlShorts, headers)
                                                }
                                                modoWatchFallback -> {
                                                    // Horizontal fallback: página watch SEM CSS que escondia o player
                                                    loadUrl(urlWatchMobile, headers)
                                                }
                                                else -> {
                                                    // Horizontal principal: embed como PÁGINA PRINCIPAL (sem iframe).
                                                    // Dentro de iframe cross-origin o vídeo renderizava preto (OOPIF).
                                                    val origemApp = "https://" + ctx.packageName
                                                    val urlEmbed = Uri.Builder()
                                                        .scheme("https")
                                                        .authority("www.youtube.com")
                                                        .appendPath("embed")
                                                        .appendPath(videoId)
                                                        .appendQueryParameter("autoplay", "1")
                                                        .appendQueryParameter("playsinline", "1")
                                                        .appendQueryParameter("rel", "0")
                                                        .appendQueryParameter("modestbranding", "1")
                                                        .appendQueryParameter("controls", "1")
                                                        .appendQueryParameter("fs", "0")
                                                        .appendQueryParameter("iv_load_policy", "3")
                                                        .appendQueryParameter("origin", origemApp)
                                                        .build()
                                                        .toString()
                                                    loadUrl(
                                                        urlEmbed,
                                                        mapOf(
                                                            "Referer" to origemApp,
                                                            "Accept-Language" to "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7"
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }

                    else -> {
                        Box(
                            modifier = videoModifier.padding(12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            AbrirNoNavegador(
                                mensagem = "Link externo fora do YouTube.",
                                videoUrl = videoUrl,
                                onFechar = onFechar
                            )
                        }
                    }
                }

                if (videoId != null && !ehShort) {
                    TextButton(
                        onClick = {
                            runCatching {
                                contextoApp.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$videoId"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                    ) {
                        Text("Abrir no YouTube", color = Color(0xFF7AB8F5), fontSize = 12.sp)
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}
