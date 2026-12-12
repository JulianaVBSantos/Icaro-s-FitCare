package br.com.icaros.fitcare.data

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/**
 * Relógio corrigido pelo servidor do Firestore.
 *
 * A resolução de conflitos da sincronização (biblioteca e catálogo) compara carimbos de data/hora.
 * Se o relógio do aparelho estiver errado, esses carimbos ficariam errados. Aqui medimos a diferença
 * entre o relógio do aparelho e o do servidor e a aplicamos a todo carimbo gravado.
 * O deslocamento fica salvo no aparelho, então edições feitas offline também usam a última medição.
 */
object RelogioServidor {
    private const val PREFS = "fitcare_relogio_servidor"
    private const val CHAVE_OFFSET = "offset_ms"
    private const val CHAVE_ULTIMA_MEDICAO = "ultima_medicao_ms"
    private const val INTERVALO_MIN_MEDICAO_MS = 10 * 60 * 1000L

    /** Hora atual (ms) corrigida pelo servidor. */
    fun agora(context: Context): Long =
        System.currentTimeMillis() + context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(CHAVE_OFFSET, 0L)

    /** Mede o deslocamento em relação ao servidor (no máximo uma vez a cada 10 min, salvo [forcar]). */
    suspend fun sincronizar(context: Context, forcar: Boolean = false): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val agoraLocal = System.currentTimeMillis()
        if (!forcar && agoraLocal - prefs.getLong(CHAVE_ULTIMA_MEDICAO, 0L) < INTERVALO_MIN_MEDICAO_MS) {
            return true
        }
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return false
        return try {
            val ref = FirebaseFirestore.getInstance().collection("usuarios").document(uid)
            val t0 = System.currentTimeMillis()
            ref.set(mapOf("relogioSync" to FieldValue.serverTimestamp()), SetOptions.merge()).await()
            val snap = ref.get(Source.SERVER).await()
            val t1 = System.currentTimeMillis()
            val servidorMs = snap.getTimestamp("relogioSync")?.toDate()?.time ?: return false
            val offset = servidorMs - (t0 + t1) / 2
            prefs.edit()
                .putLong(CHAVE_OFFSET, offset)
                .putLong(CHAVE_ULTIMA_MEDICAO, t1)
                .apply()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }
}
