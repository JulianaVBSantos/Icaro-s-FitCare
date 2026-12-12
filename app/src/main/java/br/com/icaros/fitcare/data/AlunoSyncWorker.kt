package br.com.icaros.fitcare.data

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import br.com.icaros.fitcare.BibliotecaProgramasStorage
import br.com.icaros.fitcare.CatalogoExerciciosStorage
import br.com.icaros.fitcare.EventoAlunoStorage
import br.com.icaros.fitcare.FitCareMessagingService
import com.google.firebase.auth.FirebaseAuth
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

class AlunoSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            Log.i(TAG, "Iniciando sincronização.")

            val database =
                FitCareDatabase.getDatabase(applicationContext)

            val firebaseUser =
                FirebaseAuth.getInstance().currentUser
                    ?: return Result.retry()

            val usuario = database.usuarioDao()
                .buscarPorFirebaseUid(firebaseUser.uid)
                ?: return Result.retry()

            if (!usuario.ativo) {
                Log.w(TAG, "Usuário local inativo.")
                return Result.failure()
            }

            val syncService = FirestoreSyncService(
                usuarioDao = database.usuarioDao(),
                database = database
            )

            when (usuario.perfil.uppercase()) {

                "PROFESSOR" -> {
                    if (!syncService.validarSessao()) {
                        Log.w(TAG, "Sessão do professor inválida.")
                        return Result.retry()
                    }

                    if (!syncService.sincronizarAlunos()) {
                        Log.e(TAG, "Falha ao enviar alunos.")
                        return Result.retry()
                    }

                    if (!syncService.sincronizarLeituraAlunos()) {
                        Log.e(TAG, "Falha ao receber alunos.")
                        return Result.retry()
                    }

                    if (!syncService.sincronizarModelosAnamnese()) {
                        Log.e(TAG, "Falha ao sincronizar modelos.")
                        return Result.retry()
                    }

                    if (!syncService.sincronizarAnamnesesAtribuidas()) {
                        Log.e(TAG, "Falha ao sincronizar anamneses atribuídas.")
                        return Result.retry()
                    }

                    // LOTE 2: Sincronização completa de catálogo, biblioteca, treinos e eventos do calendário
                    CatalogoExerciciosStorage.sincronizarCatalogoComFirestore(applicationContext)
                    BibliotecaProgramasStorage.sincronizarBibliotecaComFirestore(applicationContext)
                    syncService.sincronizarTreinos()
                    syncService.sincronizarEventosAlunosProfessor(applicationContext)
                    syncService.sincronizarNotificacoesLidasProfessor(applicationContext)

                    // Sem servidor/Cloud Function: avisa o professor, mesmo com o app fechado,
                    // sobre treinos concluídos que chegaram nesta sincronização.
                    notificarTreinosConcluidosPendentes(database)
                }

                "ALUNO" -> {
                    if (!syncService.sincronizarAnamnesesAtribuidasDoAluno()) {
                        Log.e(TAG, "Falha ao sincronizar anamneses do aluno.")
                        return Result.retry()
                    }

                    syncService.sincronizarTreinosDoAluno()
                }

                else -> {
                    Log.e(
                        TAG,
                        "Perfil sem permissão para sincronização: ${usuario.perfil}"
                    )
                    return Result.failure()
                }
            }

            Log.i(TAG, "Sincronização concluída com sucesso.")
            Result.success()

        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Erro inesperado durante a sincronização.", e)
            Result.retry()
        }
    }

    private suspend fun notificarTreinosConcluidosPendentes(database: FitCareDatabase) {
        try {
            val prefs = applicationContext.getSharedPreferences(
                "fitcare_notificacoes",
                Context.MODE_PRIVATE
            )
            val lidas = prefs.getStringSet("notificacoes_lidas_ids", emptySet())
                ?.toSet().orEmpty()
            val jaNotificadas = prefs.getStringSet("notificacoes_push_exibidas_ids", emptySet())
                ?.toMutableSet() ?: mutableSetOf()
            var houveNova = false

            val conclusoes = EventoAlunoStorage(applicationContext).listarTodos()
                .filter {
                    it.tipo.equals("Treino", ignoreCase = true) &&
                            it.titulo.startsWith("Treino concluído", ignoreCase = true)
                }
                .sortedByDescending { it.id }
                .take(40)

            for (ev in conclusoes) {
                val chave = "conclusao_${ev.id}"
                if (chave in lidas || chave in jaNotificadas) continue
                val nomeAluno = database.alunoDao().buscarPorIdDireto(ev.alunoId)?.nome ?: "Aluno"
                val detalhe = ev.titulo.removePrefix("Treino concluído: ").ifBlank { ev.titulo }
                FitCareMessagingService.exibirNotificacao(
                    context = applicationContext,
                    titulo = "Treino concluído",
                    mensagem = "$nomeAluno finalizou: $detalhe",
                    notificacaoId = (ev.id % Int.MAX_VALUE).toInt()
                )
                jaNotificadas.add(chave)
                houveNova = true
            }
            if (houveNova) {
                prefs.edit()
                    .putStringSet("notificacoes_push_exibidas_ids", jaNotificadas)
                    .apply()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Falha ao notificar treinos concluídos.", e)
        }
    }

    companion object {

        private const val TAG = "AlunoSyncWorker"

        const val WORK_NAME = "aluno_sync"
        const val PERIODIC_WORK_NAME = "aluno_sync_periodico"

        private const val INTERVALO_PERIODICO_MINUTOS = 15L

        private fun criarRestricoes(): Constraints {
            return Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
        }

        fun agendar(context: Context) {
            val requisicao =
                OneTimeWorkRequestBuilder<AlunoSyncWorker>()
                    .setConstraints(criarRestricoes())
                    .setBackoffCriteria(
                        BackoffPolicy.EXPONENTIAL,
                        30,
                        TimeUnit.SECONDS
                    )
                    .build()

            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(
                    WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    requisicao
                )

            Log.i(TAG, "Sincronização imediata agendada.")
        }

        fun agendarPeriodica(context: Context) {
            val requisicao =
                PeriodicWorkRequestBuilder<AlunoSyncWorker>(
                    INTERVALO_PERIODICO_MINUTOS,
                    TimeUnit.MINUTES
                )
                    .setConstraints(criarRestricoes())
                    .setBackoffCriteria(
                        BackoffPolicy.EXPONENTIAL,
                        30,
                        TimeUnit.SECONDS
                    )
                    .build()

            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    requisicao
                )

            Log.i(TAG, "Sincronização periódica agendada.")
        }

        fun cancelarPeriodica(context: Context) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(PERIODIC_WORK_NAME)

            Log.i(TAG, "Sincronização periódica cancelada.")
        }
    }
}