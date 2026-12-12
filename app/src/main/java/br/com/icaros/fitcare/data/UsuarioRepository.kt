package br.com.icaros.fitcare.data

import com.google.firebase.auth.EmailAuthProvider
import android.content.Context
import android.util.Base64
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import br.com.icaros.fitcare.BuildConfig

class UsuarioRepository(
    private val usuarioDao: UsuarioDao,
    private val context: Context
) {

    companion object {
        private const val PERFIL_PROFESSOR = "PROFESSOR"
        private const val PERFIL_ALUNO = "ALUNO"
        private const val PERFIL_ADMIN = "ADMIN"

        private const val UID_ADMIN_AUTORIZADO = BuildConfig.ADMIN_UID
        private const val NOME_FIREBASE_APP_SECUNDARIO = "FitCareTeacherProvisioning"
        private const val EMAIL_PROFESSOR_INICIAL = BuildConfig.PROFESSOR_EMAIL
        private const val EMAIL_ADMIN_INICIAL = BuildConfig.ADMIN_EMAIL
    }

    // FIREBASE AUTHENTICATION

    private suspend fun autenticarFirebase(
        usuario: UsuarioEntity,
        senha: String
    ): UsuarioEntity {

        val auth = FirebaseAuth.getInstance()

        val firebaseUser = if (usuario.firebaseUid.isNullOrBlank()) {
            try {
                auth.createUserWithEmailAndPassword(
                    usuario.email,
                    senha
                ).await().user
            } catch (e: FirebaseAuthUserCollisionException) {
                auth.signInWithEmailAndPassword(
                    usuario.email,
                    senha
                ).await().user
            }
        } else {
            auth.signInWithEmailAndPassword(
                usuario.email,
                senha
            ).await().user
        } ?: throw IllegalStateException(
            "O Firebase não retornou os dados da conta."
        )

        val uid = firebaseUser.uid

        try {
            if (!usuario.firebaseUid.isNullOrBlank() && usuario.firebaseUid != uid) {
                throw IllegalStateException(
                    "A identificação da conta no Firebase não corresponde ao cadastro local."
                )
            }

            var usuarioAtualizado = usuario

            if (usuario.firebaseUid.isNullOrBlank()) {
                val alterados = usuarioDao.atualizarFirebaseUid(
                    usuarioId = usuario.id,
                    firebaseUid = uid
                )

                check(alterados == 1) {
                    "Não foi possível associar a conta ao Firebase no banco local."
                }

                usuarioAtualizado = usuario.copy(firebaseUid = uid)
            }

            if (usuarioAtualizado.perfil == PERFIL_ALUNO) {
                vincularAlunoAoFirebase(
                    usuario = usuarioAtualizado,
                    uid = uid
                )
            }

            return usuarioAtualizado

        } catch (e: Exception) {
            auth.signOut()
            throw e
        }
    }

    private suspend fun vincularAlunoAoFirebase(
        usuario: UsuarioEntity,
        uid: String
    ) {
        require(usuario.perfil == PERFIL_ALUNO) {
            "Operação permitida somente para alunos."
        }

        require(usuario.email.isNotBlank()) {
            "O aluno não possui e-mail cadastrado."
        }

        require(uid.isNotBlank()) {
            "UID Firebase inválido."
        }

        val emailNormalizado = usuario.email.trim().lowercase()

        val resultado = FirebaseFirestore.getInstance()
            .collection("alunos")
            .whereEqualTo("email", emailNormalizado)
            .get()
            .await()

        val documento = resultado.documents.firstOrNull()
            ?: FirebaseFirestore.getInstance()
                .collection("alunos")
                .whereEqualTo("email", usuario.email.trim())
                .get()
                .await()
                .documents
                .firstOrNull()
            ?: throw IllegalArgumentException(
                "Cadastro remoto do aluno não encontrado. Peça ao professor para sincronizar seus dados."
            )

        val emailRemoto = documento.getString("email")?.trim()?.lowercase()

        require(emailRemoto == emailNormalizado) {
            "O e-mail do cadastro remoto não corresponde ao aluno autenticado."
        }

        val uidExistente = documento.getString("alunoAuthUid")

        require(uidExistente.isNullOrBlank() || uidExistente == uid) {
            "Este cadastro de aluno já está vinculado a outra conta Firebase."
        }

        if (uidExistente.isNullOrBlank()) {
            documento.reference.update(
                "alunoAuthUid",
                uid
            ).await()
        }
    }

    // LOGIN DO ALUNO MULTI-DISPOSITIVO
    // LOGIN DO ALUNO MULTI-DISPOSITIVO
    private suspend fun entrarAlunoFirebase(
        email: String,
        senha: String
    ): UsuarioEntity {
        val auth = FirebaseAuth.getInstance()

        val firebaseUser = try {
            auth.signInWithEmailAndPassword(email, senha).await().user
        } catch (e: Exception) {
            val usuarioLocal = usuarioDao.buscarPorEmail(email)
            if (
                usuarioLocal != null &&
                usuarioLocal.perfil == PERFIL_ALUNO &&
                usuarioLocal.ativo &&
                verificarSenha(senha, usuarioLocal.senhaHash)
            ) {
                try {
                    auth.createUserWithEmailAndPassword(email, senha).await().user
                } catch (netErr: FirebaseNetworkException) {
                    throw IllegalStateException("Sem conexão com a internet. Verifique sua rede e tente novamente.")
                } catch (authErr: Exception) {
                    throw IllegalArgumentException("E-mail ou senha incorretos.")
                }
            } else {
                throw IllegalArgumentException("E-mail ou senha incorretos.")
            }
        } ?: throw IllegalStateException("O Firebase não retornou os dados da conta.")

        val uid = firebaseUser.uid

        try {
            val firestore = FirebaseFirestore.getInstance()
            var resultado = firestore
                .collection("alunos")
                .whereEqualTo("email", email)
                .get()
                .await()

            if (resultado.isEmpty) {
                resultado = firestore
                    .collection("alunos")
                    .whereEqualTo("alunoAuthUid", uid)
                    .get()
                    .await()
            }

            val documentoAluno = resultado.documents.firstOrNull()
                ?: throw IllegalStateException(
                    "Cadastro de aluno não encontrado no servidor. Solicite ao professor que sincronize seu cadastro."
                )

            val uidExistente = documentoAluno.getString("alunoAuthUid")
            if (!uidExistente.isNullOrBlank() && uidExistente != uid) {
                throw IllegalStateException(
                    "Este cadastro já está vinculado a outra conta."
                )
            }

            if (uidExistente.isNullOrBlank()) {
                documentoAluno.reference.update("alunoAuthUid", uid).await()
            }

            val database = FitCareDatabase.getDatabase(context)
            val alunoDao = database.alunoDao()

            val alunoFirebaseId = documentoAluno.getString("firebaseId") ?: documentoAluno.id

            val nomeAluno = documentoAluno.getString("nome")?.takeIf { it.isNotBlank() }
                ?: email.substringBefore("@")

            val alunoLocalExistente = alunoDao.buscarPorFirebaseId(alunoFirebaseId)
                ?: alunoDao.buscarPorEmail(email)
            val alunoPorFbId = alunoDao.buscarPorFirebaseId(alunoFirebaseId)
            val alunoPorEmail = alunoDao.buscarPorEmail(email)

            // Se existe registro local com o mesmo e-mail, mas de um cadastro anterior (outro firebaseId),
            // remove o registro antigo e limpa os caches locais para iniciar um cadastro novo e limpo.
            if (alunoPorEmail != null && alunoPorEmail.firebaseId != alunoFirebaseId) {
                val idAntigo = alunoPorEmail.id
                context.getSharedPreferences("fitcare_freq_aluno_$idAntigo", Context.MODE_PRIVATE)
                    .edit().clear().apply()
                context.getSharedPreferences("fitcare_execucao_aluno_$idAntigo", Context.MODE_PRIVATE)
                    .edit().clear().apply()
                context.getSharedPreferences("fitcare_treino_ativo_$idAntigo", Context.MODE_PRIVATE)
                    .edit().clear().apply()
                alunoDao.excluir(alunoPorEmail)
                val prefsSessao = context.getSharedPreferences("fitcare_sessao", Context.MODE_PRIVATE)
                prefsSessao.edit()
                    .remove("info_prof_nome_$idAntigo")
                    .remove("info_prof_foto_$idAntigo")
                    .remove("aluno_id_resolvido")
                    .apply()
            }

            val alunoLocalId = if (alunoPorFbId != null) {
                alunoDao.atualizar(
                    alunoPorFbId.copy(
                        nome = nomeAluno,
                        email = email,
                        dataCadastro = documentoAluno.getString("dataCadastro")
                            ?: alunoPorFbId.dataCadastro,
                        objetivo = documentoAluno.getString("objetivo")
                            ?: alunoPorFbId.objetivo,
                        status = documentoAluno.getString("status")?.takeIf { it.isNotBlank() }
                            ?: alunoPorFbId.status,
                        observacoesProfissionais = documentoAluno.getString("observacoesProfissionais")
                            ?: alunoPorFbId.observacoesProfissionais,
                        condicoes = documentoAluno.getString("condicoes")
                            ?: alunoPorFbId.condicoes,
                        restricoes = documentoAluno.getString("restricoes")
                            ?: alunoPorFbId.restricoes,
                        firebaseId = alunoFirebaseId
                    )
                )
                alunoPorFbId.id
            } else {
                alunoDao.inserir(
                    AlunoEntity(
                        nome = nomeAluno,
                        email = email,
                        dataCadastro = documentoAluno.getString("dataCadastro") ?: "",
                        objetivo = documentoAluno.getString("objetivo") ?: "",
                        status = documentoAluno.getString("status")?.takeIf { it.isNotBlank() }
                            ?: "Normal",
                        observacoesProfissionais = documentoAluno.getString("observacoesProfissionais")
                            ?: "",
                        condicoes = documentoAluno.getString("condicoes") ?: "",
                        restricoes = documentoAluno.getString("restricoes") ?: "",
                        professorId = null,
                        firebaseId = alunoFirebaseId
                    )
                )
            }
            val usuarioPorUid = usuarioDao.buscarPorFirebaseUid(uid)
            val usuarioPorEmail = usuarioDao.buscarPorEmail(email)
            val usuarioLocal = usuarioPorUid ?: usuarioPorEmail
            val usuarioFinal = if (usuarioLocal != null) {
                usuarioDao.atualizarSenha(usuarioLocal.id, gerarHashSenha(senha))
                if (usuarioLocal.firebaseUid.isNullOrBlank()) {
                    usuarioDao.atualizarFirebaseUid(usuarioLocal.id, uid)
                }
                usuarioLocal.copy(
                    nome = nomeAluno,
                    email = email,
                    senhaHash = gerarHashSenha(senha),
                    perfil = PERFIL_ALUNO,
                    alunoId = alunoLocalId,
                    ativo = true,
                    firebaseUid = uid
                )
            } else {
                val novoUsuario = UsuarioEntity(
                    nome = nomeAluno,
                    email = email,
                    senhaHash = gerarHashSenha(senha),
                    perfil = PERFIL_ALUNO,
                    alunoId = alunoLocalId,
                    ativo = true,
                    firebaseUid = uid
                )
                val novoId = usuarioDao.inserir(novoUsuario)
                novoUsuario.copy(id = novoId)
            }
            SessaoUsuario.iniciar(usuarioFinal)
            return usuarioFinal
        } catch (e: Exception) {
            auth.signOut()
            throw e
        }
    }

    // LOGIN DO PROFESSOR PELO FIREBASE
    // LOGIN DO PROFESSOR PELO FIREBASE
    private suspend fun entrarProfessorFirebase(
        email: String,
        senha: String
    ): UsuarioEntity {
        val auth = FirebaseAuth.getInstance()
        val firebaseUser = try {
            auth.signInWithEmailAndPassword(email, senha).await().user
        } catch (e: FirebaseNetworkException) {
            throw IllegalStateException("Sem conexão com a internet. Verifique sua rede e tente novamente.")
        } catch (e: Exception) {
            throw IllegalArgumentException("E-mail ou senha incorretos.")
        } ?: throw IllegalStateException(
            "O Firebase não retornou os dados da conta."
        )
        val uid = firebaseUser.uid
        try {
            val documento = FirebaseFirestore.getInstance()
                .collection("usuarios")
                .document(uid)
                .get()
                .await()
            if (!documento.exists()) {
                throw IllegalStateException(
                    "Não existe autorização cadastrada para esta conta."
                )
            }
            val perfilRemoto = documento.getString("perfil")
            val ativoRemoto = documento.getBoolean("ativo")
            if (perfilRemoto != PERFIL_PROFESSOR || ativoRemoto != true) {
                throw IllegalStateException(
                    "Esta conta não possui autorização ativa para acessar o perfil de professor."
                )
            }

            val nomeRemoto = documento.getString("nome")?.takeIf { it.isNotBlank() }
                ?: firebaseUser.displayName?.takeIf { it.isNotBlank() }
                ?: email.substringBefore("@")
            val usuarioPorUid = usuarioDao.buscarPorFirebaseUid(uid)
            val usuarioPorEmail = usuarioDao.buscarPorEmail(email)
            if (
                usuarioPorUid != null &&
                usuarioPorEmail != null &&
                usuarioPorUid.id != usuarioPorEmail.id
            ) {
                throw IllegalStateException(
                    "Existem cadastros locais conflitantes para esta conta."
                )
            }
            val usuarioLocal = usuarioPorUid ?: usuarioPorEmail
            val usuarioFinal = if (usuarioLocal != null) {
                if (usuarioLocal.perfil != PERFIL_PROFESSOR) {
                    throw IllegalStateException(
                        "O cadastro local não pertence ao perfil de professor."
                    )
                }
                if (usuarioLocal.email != email) {
                    throw IllegalStateException(
                        "O e-mail do cadastro local não corresponde à conta autenticada."
                    )
                }
                if (!usuarioLocal.firebaseUid.isNullOrBlank() && usuarioLocal.firebaseUid != uid) {
                    throw IllegalStateException(
                        "Este e-mail já está associado a outra conta Firebase."
                    )
                }
                usuarioDao.atualizarProfessorComDadosFirebase(
                    usuarioId = usuarioLocal.id,
                    nome = nomeRemoto,
                    email = email,
                    ativo = true,
                    firebaseUid = uid
                )
                usuarioLocal.copy(
                    nome = nomeRemoto,
                    ativo = true,
                    firebaseUid = uid
                )
            } else {
                val novoUsuario = UsuarioEntity(
                    nome = nomeRemoto,
                    email = email,
                    senhaHash = gerarHashSenha(senha),
                    perfil = PERFIL_PROFESSOR,
                    ativo = true,
                    firebaseUid = uid
                )
                val novoId = usuarioDao.inserir(novoUsuario)
                novoUsuario.copy(id = novoId)
            }
            SessaoUsuario.iniciar(usuarioFinal)
            return usuarioFinal
        } catch (e: Exception) {
            auth.signOut()
            throw e
        }
    }

    private fun obterFirebaseAppSecundario(): FirebaseApp {
        return try {
            FirebaseApp.getInstance(NOME_FIREBASE_APP_SECUNDARIO)
        } catch (e: IllegalStateException) {
            FirebaseApp.initializeApp(
                context.applicationContext,
                FirebaseApp.getInstance().options,
                NOME_FIREBASE_APP_SECUNDARIO
            ) ?: throw IllegalStateException(
                "Não foi possível inicializar o Firebase Authentication secundário."
            )
        }
    }

    // LOGIN ADMINISTRATIVO
    private suspend fun entrarAdminFirebase(
        email: String,
        senha: String
    ): UsuarioEntity {
        val auth = FirebaseAuth.getInstance()
        val firebaseUser = try {
            auth.signInWithEmailAndPassword(email, senha).await().user
        } catch (e: FirebaseNetworkException) {
            throw IllegalStateException("Sem conexão com a internet. Verifique sua rede e tente novamente.")
        } catch (e: Exception) {
            auth.signOut()
            throw IllegalArgumentException(
                "Falha na autenticação administrativa: ${e.message ?: "verifique e-mail e senha."}"
            )
        } ?: throw IllegalStateException(
            "O Firebase Authentication não retornou a conta administrativa."
        )
        try {
            require(firebaseUser.uid == UID_ADMIN_AUTORIZADO) {
                "Esta conta não está autorizada como administradora do Ícaros FitCare."
            }
            require(email.equals(EMAIL_ADMIN_INICIAL, ignoreCase = true)) {
                "E-mail administrativo inválido."
            }
            val usuarioPorEmail = usuarioDao.buscarPorEmail(EMAIL_ADMIN_INICIAL)
            val usuarioPorUid = usuarioDao.buscarPorFirebaseUid(UID_ADMIN_AUTORIZADO)
            val usuarioLocal = usuarioPorEmail ?: usuarioPorUid
            val usuarioAutenticado = if (usuarioLocal != null) {
                require(
                    usuarioLocal.perfil == PERFIL_ADMIN && usuarioLocal.ativo
                ) {
                    "Já existe um cadastro local incompatível com a conta administrativa."
                }
                if (usuarioLocal.firebaseUid.isNullOrBlank()) {
                    usuarioDao.atualizarFirebaseUid(
                        usuarioId = usuarioLocal.id,
                        firebaseUid = UID_ADMIN_AUTORIZADO
                    )
                }
                usuarioLocal.copy(
                    email = EMAIL_ADMIN_INICIAL,
                    firebaseUid = UID_ADMIN_AUTORIZADO
                )
            } else {
                val novoAdmin = UsuarioEntity(
                    nome = firebaseUser.displayName?.takeIf { it.isNotBlank() }
                        ?: "Administrador",
                    email = EMAIL_ADMIN_INICIAL,
                    senhaHash = gerarHashSenha(senha),
                    perfil = PERFIL_ADMIN,
                    ativo = true,
                    firebaseUid = UID_ADMIN_AUTORIZADO
                )
                val novoId = usuarioDao.inserir(novoAdmin)
                novoAdmin.copy(id = novoId)
            }
            try {
                registrarConfiguracaoAdmin(UID_ADMIN_AUTORIZADO)
            } catch (e: Exception) {
            }
            SessaoUsuario.iniciar(usuarioAutenticado)
            return usuarioAutenticado
        } catch (e: Exception) {
            auth.signOut()
            throw e
        }
    }

    private suspend fun registrarConfiguracaoAdmin(uid: String) {
        require(uid == UID_ADMIN_AUTORIZADO) {
            "UID administrativo não autorizado."
        }
        FirebaseFirestore.getInstance()
            .collection("configuracao")
            .document("admin")
            .set(
                mapOf(
                    "uid" to UID_ADMIN_AUTORIZADO,
                    "configurado" to true
                ),
                SetOptions.merge()
            )
            .await()
    }

    // CRIAÇÃO DO ADMINISTRADOR INICIAL
    suspend fun criarAdminInicial(
        nome: String,
        email: String,
        senha: String,
        emailProfessorInicial: String,
        senhaProfessorInicial: String
    ): UsuarioEntity {
        validarCadastro(nome, email, senha)
        val emailNormalizado = email.trim().lowercase()
        val emailProfessorNormalizado = emailProfessorInicial.trim().lowercase()
        require(emailNormalizado == EMAIL_ADMIN_INICIAL) {
            "O e-mail informado não está autorizado para a conta administrativa."
        }
        require(emailProfessorNormalizado == EMAIL_PROFESSOR_INICIAL) {
            "Informe o e-mail do professor inicial."
        }
        require(senhaProfessorInicial.isNotBlank()) {
            "Informe a senha do professor inicial."
        }
        val professorInicial = usuarioDao.buscarPorEmail(EMAIL_PROFESSOR_INICIAL)
            ?: throw IllegalArgumentException(
                "A conta do professor inicial não foi encontrada."
            )
        require(
            professorInicial.perfil == PERFIL_PROFESSOR && professorInicial.ativo
        ) {
            "A conta do professor inicial precisa estar ativa."
        }
        require(
            verificarSenha(senhaProfessorInicial, professorInicial.senhaHash)
        ) {
            "A autenticação do professor inicial falhou."
        }
        require(
            usuarioDao.buscarPorEmail(EMAIL_ADMIN_INICIAL) == null
        ) {
            "A conta administrativa inicial já foi criada."
        }
        val admin = UsuarioEntity(
            nome = nome.trim(),
            email = EMAIL_ADMIN_INICIAL,
            senhaHash = gerarHashSenha(senha),
            perfil = PERFIL_ADMIN,
            ativo = true
        )
        val id = usuarioDao.inserirAdminInicial(admin)
        val adminCriado = admin.copy(id = id)
        val adminAutenticado = autenticarFirebase(
            usuario = adminCriado,
            senha = senha
        )
        require(adminAutenticado.firebaseUid == UID_ADMIN_AUTORIZADO) {
            "A conta autenticada não corresponde ao UID administrativo autorizado."
        }
        registrarConfiguracaoAdmin(UID_ADMIN_AUTORIZADO)
        SessaoUsuario.iniciar(adminAutenticado)
        return adminAutenticado
    }

    // CADASTRO DE PROFESSOR
    suspend fun cadastrarProfessor(
        nome: String,
        email: String,
        senha: String
    ): UsuarioEntity {
        exigirAdminAtivo()
        validarCadastro(nome, email, senha)
        val emailNormalizado = email.trim().lowercase()
        require(
            FirebaseAuth.getInstance().currentUser?.uid == UID_ADMIN_AUTORIZADO
        ) {
            "A sessão administrativa do Firebase não está autorizada para cadastrar professores."
        }
        require(
            usuarioDao.buscarPorEmail(emailNormalizado) == null
        ) {
            "Este e-mail já está cadastrado."
        }
        val appSecundario = obterFirebaseAppSecundario()
        val authSecundario = FirebaseAuth.getInstance(appSecundario)
        var contaCriadaAgora = false
        val firebaseUser = try {
            authSecundario.createUserWithEmailAndPassword(
                emailNormalizado,
                senha
            ).await().user.also {
                contaCriadaAgora = true
            }
        } catch (e: FirebaseAuthUserCollisionException) {
            try {
                authSecundario.signInWithEmailAndPassword(
                    emailNormalizado,
                    senha
                ).await().user
            } catch (signInErr: Exception) {
                try {
                    authSecundario.sendPasswordResetEmail(emailNormalizado).await()
                } catch (resetErr: Exception) {
                }
                throw IllegalArgumentException(
                    "Este e-mail já estava registrado no Firebase Authentication. Enviamos um e-mail de redefinição de senha para $emailNormalizado; após redefinir, cadastre-o novamente com a nova senha."
                )
            }
        } ?: throw IllegalStateException(
            "O Firebase Authentication não retornou a conta do professor."
        )
        val uidProfessor = firebaseUser.uid
        try {
            FirebaseFirestore.getInstance()
                .collection("usuarios")
                .document(uidProfessor)
                .set(
                    mapOf(
                        "nome" to nome.trim(),
                        "email" to emailNormalizado,
                        "perfil" to PERFIL_PROFESSOR,
                        "ativo" to true,
                        "dataCadastro" to System.currentTimeMillis(),
                        "criadoPor" to UID_ADMIN_AUTORIZADO
                    ),
                    SetOptions.merge()
                )
                .await()

            val existenteNoRoom = usuarioDao.buscarPorFirebaseUid(uidProfessor)
                ?: usuarioDao.buscarPorEmail(emailNormalizado)
            return if (existenteNoRoom != null) {
                usuarioDao.atualizarProfessorComDadosFirebase(
                    usuarioId = existenteNoRoom.id,
                    nome = nome.trim(),
                    email = emailNormalizado,
                    ativo = true,
                    firebaseUid = uidProfessor
                )
                usuarioDao.atualizarSenha(existenteNoRoom.id, gerarHashSenha(senha))
                existenteNoRoom.copy(
                    nome = nome.trim(),
                    email = emailNormalizado,
                    ativo = true,
                    firebaseUid = uidProfessor
                )
            } else {
                val usuario = UsuarioEntity(
                    nome = nome.trim(),
                    email = emailNormalizado,
                    senhaHash = gerarHashSenha(senha),
                    perfil = PERFIL_PROFESSOR,
                    ativo = true,
                    firebaseUid = uidProfessor
                )
                val id = usuarioDao.inserir(usuario)
                usuario.copy(id = id)
            }
        } catch (e: Exception) {
            if (contaCriadaAgora) {
                try {
                    authSecundario.currentUser?.delete()?.await()
                } catch (delErr: Exception) {
                }
            }
            throw e
        } finally {
            authSecundario.signOut()
        }
    }

    // CADASTRO DE ALUNO (COM VALIDAÇÃO CONSISTENTE NO FIREBASE AUTH)
    suspend fun cadastrarAluno(
        nome: String,
        email: String,
        senha: String,
        alunoId: Long
    ): UsuarioEntity {
        validarCadastro(nome, email, senha)
        require(alunoId > 0) {
            "É necessário informar um cadastro de aluno válido."
        }
        val professorAtual = exigirProfessorAtivo()
        require(
            usuarioDao.alunoPertenceAoProfessor(alunoId, professorAtual.id)
        ) {
            "Você não tem permissão para criar acesso para este aluno."
        }
        val emailNormalizado = email.trim().lowercase()
        val database = FitCareDatabase.getDatabase(context)
        val usuarioExistente = usuarioDao.buscarPorEmail(emailNormalizado)
        if (usuarioExistente != null) {
            val alunoVinculado = usuarioExistente.alunoId?.let {
                database.alunoDao().buscarPorIdDireto(it)
            }
            if (usuarioExistente.perfil == PERFIL_ALUNO && alunoVinculado == null) {
                usuarioDao.excluirUsuarioAluno(usuarioExistente.id)
            } else {
                throw IllegalArgumentException("Este e-mail já está cadastrado.")
            }
        }
        require(
            usuarioDao.buscarPorAlunoId(alunoId) == null
        ) {
            "Este aluno já possui uma conta."
        }
        val appSecundario = obterFirebaseAppSecundario()
        val authSecundario = FirebaseAuth.getInstance(appSecundario)
        val uidAluno: String
        try {
            val userSecundario = try {
                authSecundario.createUserWithEmailAndPassword(
                    emailNormalizado,
                    senha
                ).await().user
            } catch (e: FirebaseAuthUserCollisionException) {
                try {
                    authSecundario.signInWithEmailAndPassword(
                        emailNormalizado,
                        senha
                    ).await().user
                } catch (signInErr: Exception) {
                    try {
                        authSecundario.sendPasswordResetEmail(emailNormalizado).await()
                    } catch (resetErr: Exception) {
                    }
                    throw IllegalArgumentException(
                        "Este e-mail já possui uma conta no Firebase com outra senha. Um link de redefinição foi enviado para $emailNormalizado."
                    )
                }
            }
            uidAluno = userSecundario?.uid
                ?: throw IllegalStateException("Não foi possível obter o identificador da conta do aluno no Firebase.")
        } finally {
            authSecundario.signOut()
        }
        val alunoEntity = database.alunoDao().buscarPorIdDireto(alunoId)
        if (alunoEntity != null && !alunoEntity.firebaseId.isNullOrBlank()) {
            try {
                val uidProf = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
                val profDoc = if (uidProf.isNotBlank()) {
                    runCatching {
                        FirebaseFirestore.getInstance()
                            .collection("usuarios")
                            .document(uidProf)
                            .get()
                            .await()
                    }.getOrNull()
                } else null

                val nomeProf = profDoc?.getString("nome")
                    ?.takeIf { it.isNotBlank() }
                    ?: professorAtual.nome
                val fotoProf = profDoc?.getString("fotoPerfilBase64")
                    ?: if (uidProf.isNotBlank()) {
                        context.getSharedPreferences("fitcare_sessao", Context.MODE_PRIVATE)
                            .getString("foto_prof_b64_$uidProf", null)
                    } else null

                val dadosAtualizacao = mutableMapOf<String, Any>(
                    "email" to emailNormalizado,
                    "nome" to nome.trim(),
                    "alunoAuthUid" to uidAluno,
                    "nomeProfessor" to nomeProf
                )
                if (uidProf.isNotBlank()) {
                    dadosAtualizacao["professorUid"] = uidProf
                }
                if (!fotoProf.isNullOrBlank()) {
                    dadosAtualizacao["fotoProfessorBase64"] = fotoProf
                }
                FirebaseFirestore.getInstance()
                    .collection("alunos")
                    .document(alunoEntity.firebaseId)
                    .set(dadosAtualizacao, SetOptions.merge())
                    .await()
            } catch (_: Exception) {
            }
        }
        val usuario = UsuarioEntity(
            nome = nome.trim(),
            email = emailNormalizado,
            senhaHash = gerarHashSenha(senha),
            perfil = PERFIL_ALUNO,
            alunoId = alunoId,
            professorId = professorAtual.id,
            firebaseUid = uidAluno
        )
        val id = usuarioDao.inserir(usuario)
        return usuario.copy(id = id)
    }

    // LOGIN
    suspend fun entrar(
        email: String,
        senha: String,
        perfilEsperado: String
    ): UsuarioEntity {
        val emailNormalizado = email.trim().lowercase()
        require(emailNormalizado.isNotBlank()) {
            "Informe seu e-mail."
        }
        require(senha.isNotBlank()) {
            "Informe sua senha."
        }
        require(
            perfilEsperado == PERFIL_PROFESSOR ||
                    perfilEsperado == PERFIL_ALUNO ||
                    perfilEsperado == PERFIL_ADMIN
        ) {
            "Perfil inválido."
        }
        if (perfilEsperado == PERFIL_PROFESSOR) {
            return entrarProfessorFirebase(
                email = emailNormalizado,
                senha = senha
            )
        }
        if (perfilEsperado == PERFIL_ADMIN) {
            return entrarAdminFirebase(
                email = emailNormalizado,
                senha = senha
            )
        }
        return entrarAlunoFirebase(
            email = emailNormalizado,
            senha = senha
        )
    }

    suspend fun autenticar(
        email: String,
        senha: String,
        perfilEsperado: String
    ): UsuarioEntity? {
        return entrar(email, senha, perfilEsperado)
    }

    // BUSCAS E RETOMADA DE SESSÃO
    suspend fun buscarPorId(id: Long): UsuarioEntity? {
        if (id <= 0) return null
        return usuarioDao.buscarPorId(id)
    }

    suspend fun buscarUsuarioAtivoPorId(
        id: Long
    ): UsuarioEntity? {
        if (id <= 0) return null
        val usuario = usuarioDao.buscarPorId(id) ?: return null
        if (!usuario.ativo) return null
        if (
            usuario.perfil != PERFIL_PROFESSOR &&
            usuario.perfil != PERFIL_ALUNO &&
            usuario.perfil != PERFIL_ADMIN
        ) return null
        if (usuario.perfil == PERFIL_ALUNO) {
            val database = FitCareDatabase.getDatabase(context)
            val alunoDao = database.alunoDao()
            val alunoAtual = usuario.alunoId?.let { alunoDao.buscarPorIdDireto(it) }
            if (alunoAtual != null) {
                return usuario
            }
            return try {
                val doc = FirebaseFirestore.getInstance()
                    .collection("alunos")
                    .whereEqualTo("email", usuario.email.trim().lowercase())
                    .get()
                    .await()
                    .documents
                    .firstOrNull() ?: return null
                val firebaseId = doc.getString("firebaseId") ?: doc.id
                val existentePorFb = alunoDao.buscarPorFirebaseId(firebaseId)
                val novoAlunoId = existentePorFb?.id ?: alunoDao.inserir(
                    AlunoEntity(
                        nome = doc.getString("nome") ?: usuario.nome,
                        email = usuario.email.trim().lowercase(),
                        dataCadastro = doc.getString("dataCadastro") ?: "",
                        objetivo = doc.getString("objetivo") ?: "",
                        status = doc.getString("status") ?: "Normal",
                        observacoesProfissionais = doc.getString("observacoesProfissionais") ?: "",
                        condicoes = doc.getString("condicoes") ?: "",
                        restricoes = doc.getString("restricoes") ?: "",
                        professorId = null,
                        firebaseId = firebaseId
                    )
                )
                usuario.copy(alunoId = novoAlunoId)
            } catch (e: Exception) {
                null
            }
        }
        if (
            usuario.perfil == PERFIL_ADMIN &&
            !usuario.email.equals(EMAIL_ADMIN_INICIAL, ignoreCase = true)
        ) return null
        return usuario
    }

    // ADMINISTRAÇÃO DE PROFESSORES
    suspend fun listarProfissionaisParaAdmin(): List<UsuarioEntity> {
        exigirAdminAtivo()
        val firestore = FirebaseFirestore.getInstance()
        val resultado = firestore
            .collection("usuarios")
            .whereEqualTo("perfil", PERFIL_PROFESSOR)
            .get()
            .await()
        val uidsRemotosAtivos = mutableSetOf<String>()
        val emailsRemotosAtivos = mutableSetOf<String>()
        for (documento in resultado.documents) {
            val uid = documento.id
            val nome = documento.getString("nome")?.trim().orEmpty()
            val email = documento.getString("email")?.trim()?.lowercase().orEmpty()
            val ativo = documento.getBoolean("ativo") ?: false
            if (uid.isBlank() || nome.isBlank() || email.isBlank()) {
                continue
            }
            uidsRemotosAtivos.add(uid)
            emailsRemotosAtivos.add(email)
            val usuarioPorUid = usuarioDao.buscarPorFirebaseUid(uid)
            val usuarioPorEmail = usuarioDao.buscarPorEmail(email)
            require(
                usuarioPorUid == null ||
                        usuarioPorEmail == null ||
                        usuarioPorUid.id == usuarioPorEmail.id
            ) {
                "Existem cadastros locais conflitantes para o professor $email."
            }
            val usuarioLocal = usuarioPorUid ?: usuarioPorEmail
            if (usuarioLocal != null) {
                require(usuarioLocal.perfil == PERFIL_PROFESSOR) {
                    "O e-mail $email já pertence a outro perfil."
                }
                require(
                    usuarioLocal.firebaseUid.isNullOrBlank() ||
                            usuarioLocal.firebaseUid == uid
                ) {
                    "O professor $email está vinculado a outra conta Firebase."
                }
                val atualizado = usuarioDao.atualizarProfessorComDadosFirebase(
                    usuarioId = usuarioLocal.id,
                    nome = nome,
                    email = email,
                    ativo = ativo,
                    firebaseUid = uid
                )
                check(atualizado == 1) {
                    "Não foi possível atualizar o professor $email no banco local."
                }
            } else {
                val novoProfessor = UsuarioEntity(
                    nome = nome,
                    email = email,
                    senhaHash = "",
                    perfil = PERFIL_PROFESSOR,
                    ativo = ativo,
                    firebaseUid = uid
                )
                usuarioDao.inserir(novoProfessor)
            }
        }
        val locaisAtuais = usuarioDao.listarProfissionaisParaAdmin()
        for (local in locaisAtuais) {
            if (local.email.equals(EMAIL_PROFESSOR_INICIAL, ignoreCase = true)) {
                continue
            }
            val existeNoServidor =
                (!local.firebaseUid.isNullOrBlank() && local.firebaseUid in uidsRemotosAtivos) ||
                        (local.email.trim().lowercase() in emailsRemotosAtivos)
            if (!existeNoServidor && !usuarioDao.professorPossuiAlunos(local.id)) {
                usuarioDao.excluirProfessor(local.id)
            }
        }
        return usuarioDao.listarProfissionaisParaAdmin()
    }

    suspend fun alterarStatusProfissional(
        professorId: Long,
        ativo: Boolean
    ) {
        exigirAdminAtivo()
        require(professorId > 0) {
            "Professor inválido."
        }
        val professor = usuarioDao.buscarPorId(professorId)
            ?: throw IllegalArgumentException("Professor não encontrado.")
        require(professor.perfil == PERFIL_PROFESSOR) {
            "A conta informada não pertence a um professor."
        }
        require(
            professor.email != EMAIL_PROFESSOR_INICIAL || ativo
        ) {
            "A conta do professor inicial não pode ser bloqueada."
        }
        professor.firebaseUid?.takeIf { it.isNotBlank() }?.let { uid ->
            FirebaseFirestore.getInstance()
                .collection("usuarios")
                .document(uid)
                .update("ativo", ativo)
                .await()
        }
        val alterados = usuarioDao.atualizarStatus(
            id = professorId,
            ativo = ativo
        )
        check(alterados == 1) {
            "Não foi possível atualizar a autorização do professor."
        }
    }

    suspend fun excluirContaProfissional(
        professorId: Long
    ) {
        exigirAdminAtivo()
        require(professorId > 0) {
            "Professor inválido."
        }
        val professor = usuarioDao.buscarPorId(professorId)
            ?: return
        require(professor.perfil == PERFIL_PROFESSOR) {
            "Somente contas profissionais podem ser excluídas."
        }
        require(professor.email != EMAIL_PROFESSOR_INICIAL) {
            "A conta do professor inicial não pode ser excluída."
        }
        require(!usuarioDao.professorPossuiAlunos(professorId)) {
            "Transfira os alunos deste professor antes de excluir sua conta."
        }
        professor.firebaseUid?.takeIf { it.isNotBlank() }?.let { uid ->
            FirebaseFirestore.getInstance()
                .collection("usuarios")
                .document(uid)
                .delete()
                .await()
        }
        val excluidos = usuarioDao.excluirProfessor(professorId)
        check(excluidos >= 0) {
            "Não foi possível excluir a conta profissional."
        }
    }

    // VÍNCULO ALUNO / PROFESSOR
    suspend fun vincularAlunoAoProfessor(
        alunoUsuarioId: Long,
        professorUsuarioId: Long
    ) {
        exigirAdminAtivo()
        require(alunoUsuarioId > 0 && professorUsuarioId > 0) {
            "Informe contas válidas."
        }
        val aluno = usuarioDao.buscarPorId(alunoUsuarioId)
            ?: throw IllegalArgumentException("Aluno não encontrado.")
        val professor = usuarioDao.buscarPorId(professorUsuarioId)
            ?: throw IllegalArgumentException("Professor não encontrado.")
        require(aluno.perfil == PERFIL_ALUNO) {
            "O usuário informado não é um aluno."
        }
        require(professor.perfil == PERFIL_PROFESSOR) {
            "O usuário informado não é um professor."
        }
        require(aluno.ativo && professor.ativo) {
            "Não é possível vincular contas inativas."
        }
        val alunoId = aluno.alunoId
            ?: throw IllegalArgumentException("A conta não possui cadastro de aluno vinculado.")
        val alterados = usuarioDao.vincularProfessorCompleto(
            usuarioId = alunoUsuarioId,
            alunoId = alunoId,
            professorId = professorUsuarioId
        )
        check(alterados) {
            "Não foi possível atualizar o vínculo do aluno."
        }
    }

    suspend fun alunoPossuiAcesso(alunoId: Long): Boolean {
        require(alunoId > 0) {
            "Aluno inválido."
        }
        val professor = exigirProfessorAtivo()
        require(
            usuarioDao.alunoPertenceAoProfessor(alunoId, professor.id)
        ) {
            "Você não tem permissão para gerenciar o acesso deste aluno."
        }
        val usuarioAluno = usuarioDao.buscarPorAlunoId(alunoId)
        if (usuarioAluno != null) {
            return true
        }
        val database = FitCareDatabase.getDatabase(context)
        val aluno = database.alunoDao().buscarPorIdDireto(alunoId) ?: return false
        val firebaseId = aluno.firebaseId ?: return false
        return try {
            val doc = FirebaseFirestore.getInstance()
                .collection("alunos")
                .document(firebaseId)
                .get()
                .await()
            val uidRemoto = doc.getString("alunoAuthUid")
            if (!uidRemoto.isNullOrBlank()) {
                usuarioDao.inserir(
                    UsuarioEntity(
                        nome = aluno.nome,
                        email = aluno.email.trim().lowercase(),
                        senhaHash = "",
                        perfil = PERFIL_ALUNO,
                        alunoId = aluno.id,
                        professorId = professor.id,
                        firebaseUid = uidRemoto
                    )
                )
                true
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    // REDEFINIÇÃO DE SENHA POR E-MAIL (gratuito, via Firebase Authentication).
    // Nenhuma senha é guardada no Firestore: a pessoa recebe um link e cria a nova senha.
    suspend fun enviarEmailRedefinicaoSenha(email: String) {
        val emailLimpo = email.trim().lowercase()
        require(android.util.Patterns.EMAIL_ADDRESS.matcher(emailLimpo).matches()) {
            "Informe um e-mail válido."
        }
        try {
            FirebaseAuth.getInstance().sendPasswordResetEmail(emailLimpo).await()
        } catch (e: FirebaseNetworkException) {
            throw IllegalStateException("Sem conexão com a internet. Verifique sua rede e tente novamente.")
        } catch (e: FirebaseTooManyRequestsException) {
            throw IllegalStateException("Muitas tentativas. Aguarde alguns minutos e tente novamente.")
        } catch (e: Exception) {
            // Não revela se o e-mail existe ou não.
        }
    }

    // ADMIN -> PROFESSOR: envia o e-mail de redefinição e devolve o endereço usado.
    suspend fun redefinirSenhaProfissional(professorId: Long): String {
        exigirAdminAtivo()
        require(professorId > 0) { "Professor inválido." }
        val professor = usuarioDao.buscarPorId(professorId)
            ?: throw IllegalArgumentException("Professor não encontrado.")
        require(professor.perfil == PERFIL_PROFESSOR) {
            "A conta informada não pertence a um professor."
        }
        enviarEmailRedefinicaoSenha(professor.email)
        return professor.email.trim().lowercase()
    }

    // PROFESSOR -> ALUNO: envia o e-mail de redefinição e devolve o endereço usado.
    suspend fun redefinirSenhaDoAluno(alunoId: Long): String {
        val professor = exigirProfessorAtivo()
        require(usuarioDao.alunoPertenceAoProfessor(alunoId, professor.id)) {
            "Você não tem permissão para alterar a senha deste aluno."
        }
        val aluno = FitCareDatabase.getDatabase(context).alunoDao().buscarPorIdDireto(alunoId)
            ?: throw IllegalStateException("Cadastro do aluno não encontrado.")
        enviarEmailRedefinicaoSenha(aluno.email)
        return aluno.email.trim().lowercase()
    }

    // VALIDAÇÃO DE SESSÃO
    private suspend fun exigirProfessorAtivo(): UsuarioEntity {
        val sessao = SessaoUsuario.usuarioAtual
            ?: throw IllegalStateException("Nenhum professor está conectado.")
        require(sessao.perfil == PERFIL_PROFESSOR) {
            "Operação permitida somente para professores."
        }
        val professor = usuarioDao.buscarPorId(sessao.id)
            ?: throw IllegalStateException("Conta profissional não encontrada.")
        require(
            professor.perfil == PERFIL_PROFESSOR && professor.ativo
        ) {
            "Esta conta profissional está inativa."
        }
        return professor
    }

    private suspend fun exigirAdminAtivo(): UsuarioEntity {
        val sessao = SessaoUsuario.usuarioAtual
            ?: throw IllegalStateException("Nenhum administrador está conectado.")
        require(sessao.perfil == PERFIL_ADMIN) {
            "Operação permitida somente ao administrador."
        }
        val admin = usuarioDao.buscarPorId(sessao.id)
            ?: throw IllegalStateException("Conta administrativa não encontrada.")
        require(
            admin.perfil == PERFIL_ADMIN &&
                    admin.ativo &&
                    admin.email.equals(EMAIL_ADMIN_INICIAL, ignoreCase = true)
        ) {
            "A conta administrativa está inativa ou inválida."
        }
        return admin
    }

    // ENCERRAR SESSÃO
    fun sair() {
        FirebaseAuth.getInstance().signOut()
        SessaoUsuario.encerrar()
    }

    // VALIDAÇÃO DE CADASTRO
    private fun validarCadastro(
        nome: String,
        email: String,
        senha: String
    ) {
        require(nome.trim().length >= 2) {
            "Informe o nome completo."
        }
        require(
            android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
        ) {
            "Informe um e-mail válido."
        }
        require(senha.length >= 8) {
            "A senha deve possuir pelo menos 8 caracteres."
        }
    }

    // HASH PBKDF2-HMAC-SHA256
    private fun gerarHashSenha(senha: String): String {
        val salt = ByteArray(16)
        SecureRandom().nextBytes(salt)
        val hash = derivarSenha(senha, salt)
        val saltBase64 = Base64.encodeToString(
            salt,
            Base64.NO_WRAP
        )
        val hashBase64 = Base64.encodeToString(
            hash,
            Base64.NO_WRAP
        )
        return "PBKDF2_SHA256_120000:$saltBase64:$hashBase64"
    }

    private fun verificarSenha(
        senha: String,
        senhaHash: String
    ): Boolean {
        return try {
            val partes = senhaHash.split(":")
            if (partes.size != 3) return false
            val cabecalho = partes.first()
            val saltStr = partes.drop(1).first()
            val hashStr = partes.last()
            val algoritmo = when (cabecalho) {
                "PBKDF2_SHA256_120000" -> "PBKDF2WithHmacSHA256"
                "PBKDF2_SHA1_120000" -> "PBKDF2WithHmacSHA1"
                else -> return false
            }
            val salt = Base64.decode(saltStr, Base64.NO_WRAP)
            val hashOriginal = Base64.decode(hashStr, Base64.NO_WRAP)
            val hashInformado = derivarSenha(senha, salt, algoritmo)
            MessageDigest.isEqual(hashOriginal, hashInformado)
        } catch (e: Exception) {
            false
        }
    }

    private fun derivarSenha(
        senha: String,
        salt: ByteArray,
        algoritmo: String = "PBKDF2WithHmacSHA256"
    ): ByteArray {
        val spec = PBEKeySpec(
            senha.toCharArray(),
            salt,
            120000,
            256
        )
        return try {
            SecretKeyFactory
                .getInstance(algoritmo)
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
        }
    }

    // ADMINISTRADOR
    suspend fun existeAdministrador(): Boolean {
        if (usuarioDao.contarAdmins() > 0) {
            return true
        }
        return try {
            val documento = FirebaseFirestore.getInstance()
                .collection("configuracao")
                .document("admin")
                .get()
                .await()
            documento.exists()
        } catch (e: Exception) {
            true
        }
    }

    suspend fun alterarMinhaSenha(
        senhaAtual: String,
        novaSenha: String
    ) {
        require(senhaAtual.isNotBlank()) { "Digite sua senha atual." }
        require(novaSenha.length >= 8) { "A nova senha deve ter pelo menos 8 caracteres." }
        require(senhaAtual != novaSenha) { "A nova senha deve ser diferente da senha antiga." }

        val sessao = SessaoUsuario.usuarioAtual
            ?: throw IllegalStateException("Nenhum usuário conectado.")
        val firebaseUser = FirebaseAuth.getInstance().currentUser
            ?: throw IllegalStateException("Sessão expirada. Entre novamente.")
        val emailUsuario = firebaseUser.email?.takeIf { it.isNotBlank() }
            ?: sessao.email.trim().lowercase()

        try {
            firebaseUser.reauthenticate(
                EmailAuthProvider.getCredential(emailUsuario, senhaAtual)
            ).await()
        } catch (e: FirebaseAuthInvalidCredentialsException) {
            throw IllegalArgumentException("Senha atual incorreta.")
        } catch (e: FirebaseTooManyRequestsException) {
            throw IllegalStateException("Muitas tentativas. Aguarde alguns minutos e tente novamente.")
        } catch (e: FirebaseNetworkException) {
            throw IllegalStateException("Sem conexão com a internet.")
        } catch (e: Exception) {
            throw IllegalStateException("Não foi possível confirmar a senha atual. Tente novamente.")
        }

        try {
            firebaseUser.updatePassword(novaSenha).await()
        } catch (e: FirebaseAuthWeakPasswordException) {
            throw IllegalArgumentException("A nova senha é muito fraca. Use letras, números e símbolos.")
        } catch (e: FirebaseNetworkException) {
            throw IllegalStateException("Sem conexão com a internet.")
        } catch (e: Exception) {
            throw IllegalStateException("Não foi possível alterar a senha. Saia, entre novamente e tente de novo.")
        }

        usuarioDao.atualizarSenha(
            id = sessao.id,
            senhaHash = gerarHashSenha(novaSenha)
        )
        context.getSharedPreferences("fitcare_sessao", Context.MODE_PRIVATE)
            .edit()
            .remove("troca_senha_obrigatoria_${firebaseUser.uid}")
            .apply()
    }

}