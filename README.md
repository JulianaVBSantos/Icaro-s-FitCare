# Ícaro's FitCare

Aplicativo Android desenvolvido em projeto de extensão universitária para apoiar profissionais de Educação Física no acompanhamento individualizado de alunos com necessidades específicas, como lesões, condições clínicas ou recuperação pós-operatória.
## Sobre o projeto

O sistema reúne cadastro, histórico clínico, anamneses digitais, exames e treinos em um único ambiente, operando offline com banco local Room (versão 17) e sincronização em nuvem via Firebase. O objetivo é facilitar a prescrição estruturada, apoiar decisões clínicas e aumentar a adesão dos alunos.

## Perfis de acesso e público-alvo

- **Administrador da Plataforma:** libera, bloqueia e monitora contas e dispositivos dos profissionais, além de disparar redefinição oficial de senha.
- **Profissional de Educação Física:** gerencia carteira, catálogo com mais de 380 exercícios e vídeos, biblioteca de fichas (A a E), periodização, anamneses e alertas clínicos.
- **Aluno:** visualiza o cartão Seu Personal, responde à anamnese obrigatória inicial, treina com timer por rodada, registra cargas em kg, relata dores e anexa exames.

## Principais funcionalidades

- **Acesso Multiperfil e Segurança:** seleção de perfil (Administrador, Professor e Aluno), autenticação independente via Firebase Authentication com fluxo oficial de redefinição de senha, persistência de sessão (*Manter-me conectado*), isolamento de carteira por vínculo profissional, regras granulares no Cloud Firestore (`regras de segurança no Cloud Firestore`) e proteção de credenciais administrativas via `BuildConfig`;
- **Gestão Completa de Alunos:** cadastro, consulta, edição, exclusão segura, pesquisa e filtros avançados por situação de acompanhamento (*S/ observação*, *Atenção* e *Prioridade*);
- **Anamnese Digital e Documentos:** criação de modelos padrão e personalizados, fluxo obrigatório no primeiro acesso do aluno com bloqueio preventivo, reenvio para reavaliação periódica, vínculo automático com condições e restrições clínicas e anexo privado de documentos médicos e imagens de comparação;
- **Linha do Tempo e Evolução:** histórico cronológico individual com registro e filtragem de dores, avaliações físicas, treinos e contatos profissionais, acompanhado de gráficos de evolução clínica e progressão permanente de cargas (`Carga × Data`);
- **Central de Atenção Automatizada:** triagem inteligente baseada em regras clínicas e operacionais (baixa frequência semanal, dor recorrente ou condição/restrição clínica ativa, avaliações pendentes/atrasadas, inatividade acima de 30 dias e vencimento de treino), com explicação dinâmica de cada filtro e classificação em *S/ observação*, *Atenção* ou *Prioridade*;
- **Biblioteca de Programas, Prescrição e Periodização Interativa:** criação de programas independentes organizados por categorias musculares com múltiplas fichas (`A–E`), duplicação, clonagem e atribuição sincronizada sem duplicação; prescrição com cartões recolhíveis, multisseleção no catálogo, replicador de séries/repetições, substituição de exercícios da mesma categoria, alerta recomendável de adesão semanal (80% proporcional ao número de fichas) e periodização hierárquica (macrociclos, mesociclos, microciclos e sessões) com calendário colorido interativo compartilhado com o aluno;
- **Notificações, Atualização e Experiência Visual:** alertas nativos integrados ao Firebase Cloud Messaging, painel interno de notificações em ambos os perfis, controle remoto de atualização obrigatória de versão APK (`configuracao/app`) e suporte completo aos temas Claro e Dark com adaptação cromática da identidade visual.

## Tecnologias

O **Ícaro's FitCare** é desenvolvido para a plataforma Android utilizando:

- **Android Studio:** ambiente de desenvolvimento, compilação e depuração;
- **Kotlin:** linguagem principal de programação;
- **Jetpack Compose:** construção das interfaces declarativas e suporte completo aos temas Claro e Dark;
- **SQLite / Room:** persistência local imediata e operação offline;
- **Firebase (Authentication, Cloud Firestore e Cloud Messaging):** autenticação multiperfil, sincronização em tempo real entre dispositivos e notificações nativas;
- **WorkManager e FileProvider:** processamento assíncrono da fila de sincronização e gerenciamento privado de arquivos médicos e mídias;
- **Figma:** prototipação inicial das interfaces;
- **Git e GitHub:** controle de versões e histórico evolutivo do código-fonte.


## Novidades da versão 1.2.0

- **Execução e descanso:** ícone compacto de relógio em exercícios simples e rodadas conjugadas (bi-set e super-set), descanso padrão de 00:30 quando vazio ou 00:00, contagem negativa em vermelho com vibração ao zerar e modal final com duração, evolução de carga e atalho para relato de dor.
- **Cargas e histórico:** registro de carga no segundo item conjugado, filtro pelo identificador real da ficha (evitando misturar fichas homônimas) e busca por nome para exercícios antigos.
- **Sincronização e alertas:** comparação por horário ajustado ao servidor (RelogioServidor), propagação de exclusões na biblioteca e no catálogo, barra inferior padronizada na biblioteca, aviso de conclusão em segundo plano (AlunoSyncWorker) e limpeza local completa ao recadastrar aluno com o mesmo e-mail.
- **Segurança e empacotamento:** credenciais via local.properties e BuildConfig, regras fora do Git público, encerramento real no Firebase Auth e backup automático desativado.

## Desenvolvimento

O projeto foi organizado em quatro sprints, com desenvolvimento incremental e acompanhamento das atividades por meio de quadro Kanban (Trello) e versionamento contínuo no GitHub.

### Planejamento das sprints e versões

- **Sprint 01 — Estrutura inicial e interfaces**

Concluída. Configuração inicial do projeto mobile com Kotlin e Jetpack Compose, estruturação da navegação e desenvolvimento das primeiras interfaces, incluindo login, dashboard, listagem e perfil do aluno.

- **Sprint 02 — Gerenciamento, persistência local e classificação inicial**

Concluída. Implementação da persistência local com Room e desenvolvimento das funcionalidades de cadastro, consulta, edição e exclusão de alunos, filtros de busca, checklist de condições e restrições físicas, regras iniciais de classificação e gerenciamento básico de treinos e exercícios.

- **Sprint 03 — Inteligência de acompanhamento, acesso multiperfil e arquitetura híbrida**

Concluída. Implementação da Linha do Tempo individual, módulo de anamnese digital, anexação privada de documentos médicos e fotos de comparação, gráficos de evolução, Central de Atenção automatizada, associação de vídeos aos exercícios e periodização hierárquica opcional. O ciclo também antecipou a implementação do sistema de acesso multiperfil (Administrador, Professor e Aluno) e a evolução para a arquitetura híbrida (Room + Firebase Auth, Cloud Firestore e FCM) com otimização de cota e notificações nativas.
ess
- **Sprint 04 — Finalização, refinamentos pós-beta (v1.1) e validação integrada**

Concluída. Entrega do fluxo obrigatório de anamnese padrão no primeiro acesso do aluno com reenvio pelo professor, unificação integral do checklist clínico, gerenciamento CRUD completo do catálogo de exercícios com reprodutor interno de vídeos, Biblioteca de Programas de Treino com múltiplas fichas (`A–E`) e backup em nuvem, editor compacto com reordenação fluida, replicação de séries/repetições e substituição de exercícios por categoria, execução de treinos na área do aluno com cronômetro de sessão, rastreamento permanente de cargas numéricas (`kg`), periodização com calendário colorido interativo sincronizado com o aluno, refinamento da Central de Atenção, extensão completa do Tema Dark, mecanismo de atualização obrigatória via Firestore, validação integrada ponta a ponta e geração do pacote instalável APK (`v1.1`).

- **Versão 1.2.0 (versionCode = 3):** persistência do treino ativo, timer por rodada, carga conjugada, sync por relógio do servidor, avisos em segundo plano e limpeza de histórico no Git.

## Status do projeto

Versão 1.2.0 concluída para distribuição via APK fora de loja (atualização controlada em configuracao/app com versaoCodigo = 3 e versaoNome = "1.2.0"). Uso acadêmico restrito conforme LICENSE.

## Licença

O **Ícaro's FitCare** é um projeto de uso restrito, desenvolvido no contexto acadêmico e destinado à utilização prevista pelos responsáveis pela solução.

O código-fonte e os demais artefatos do projeto não podem ser copiados, modificados, distribuídos ou utilizados para outras finalidades sem autorização prévia dos responsáveis pelo projeto.

Consulte o arquivo `LICENSE` para obter informações sobre as condições de uso.
