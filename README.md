# Ícaro's FitCare

Aplicativo mobile voltado ao acompanhamento individualizado de alunos durante a prática de exercícios físicos, com foco em pessoas que apresentam necessidades específicas, como limitações decorrentes de lesões, condições clínicas ou períodos de recuperação pós-operatória.

## Sobre o projeto

O **Ícaro's FitCare** é uma solução mobile desenvolvida por meio de um projeto de extensão universitária para auxiliar o profissional de Educação Física na gestão integrada de seus atendimentos remotos e presenciais.

A proposta centraliza as informações cadastrais, clínicas e de treinamento de cada aluno, substituindo controles antes dispersos entre planilhas e aplicativos de mensagens. Com acesso multiperfil sincronizado em nuvem e operação offline-first, a solução permite ao profissional planejar treinos estruturados, acompanhar a evolução histórica e identificar prioridades de atenção, enquanto o próprio aluno participa ativamente respondendo anamneses digitais obrigatórias, anexando documentos médicos e registrando a execução e evolução de cargas de seus treinos.

## Objetivo

Desenvolver uma solução mobile para Android que facilite o gerenciamento de alunos, a prescrição estruturada de treinamentos e o acompanhamento clínico individualizado, apoiando a tomada de decisão do profissional e a adesão dos atendidos.

## Perfis de acesso e público-alvo

- **Administrador da Plataforma:** gerencia a autorização, o bloqueio em tempo real e o monitoramento de dispositivos das contas profissionais;
- **Profissional de Educação Física:** gerencia alunos, mantém catálogo completo de exercícios (cadastro, edição, exclusão e vídeos demonstrativos), prescreve treinos com reordenação e recomendação técnica de frequência, estrutura periodização hierárquica interativa, atribui anamneses, registra ocorrências na linha do tempo e monitora alertas da Central de Atenção;
- **Alunos:** preenchem anamneses digitais obrigatórias no primeiro acesso, executam treinos com cronômetro de sessão, registram cargas numéricas com gráficos/planilha de evolução, relatam dores durante o treino, consultam sua periodização interativa e anexam exames médicos e fotos de comparação física.

## Principais funcionalidades

- **Acesso Multiperfil e Segurança:** seleção de perfil (Administrador, Professor e Aluno), autenticação independente via Firebase Authentication, persistência de sessão (*Manter-me conectado*), isolamento de carteira por vínculo profissional e proteção de credenciais administrativas via `BuildConfig`;
- **Gestão Completa de Alunos:** cadastro, consulta, edição, exclusão segura, pesquisa e filtros avançados por situação de acompanhamento;
- **Anamnese Digital e Documentos:** criação de modelos padrão e personalizados, fluxo obrigatório no primeiro acesso do aluno com bloqueio preventivo, reenvio para reavaliação periódica, vínculo automático com condições e restrições clínicas e anexo privado de documentos médicos e imagens de comparação;
- **Linha do Tempo e Evolução:** histórico cronológico individual com registro e filtragem de dores, avaliações físicas, treinos e contatos profissionais, acompanhado de gráficos de evolução clínica e progressão permanente de cargas (`Carga × Data`);
- **Central de Atenção Automatizada:** triagem inteligente baseada em sete regras clínicas e operacionais (baixa frequência, dor recorrente, avaliações pendentes/atrasadas, ausência de contato, vencimento de treino e condições/restrições ativas), classificando os alunos em *Normal*, *Atenção* ou *Prioridade*;
- **Catálogo de Exercícios, Vídeos e Periodização Interativa:** gerenciamento CRUD completo de exercícios (cadastro, edição, exclusão com confirmação, filtros *Com vídeo* / *Sem vídeo* e reprodutor interno), prescrição de treinos com reordenação por arrastar e soltar, alerta recomendável de adesão semanal (80%) e periodização hierárquica (macrociclos, mesociclos, microciclos e sessões) com calendário colorido interativo compartilhado em modo somente leitura com o aluno;
- **Notificações e Experiência Visual:** alertas nativos integrados ao Firebase Cloud Messaging, painel interno de notificações em ambos os perfis e suporte completo aos temas Claro e Dark com adaptação cromática da identidade visual.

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

## Desenvolvimento

O projeto foi organizado em quatro sprints, com desenvolvimento incremental e acompanhamento das atividades por meio de quadro Kanban (Trello) e versionamento contínuo no GitHub.

### Planejamento das sprints

**Sprint 01 — Estrutura inicial e interfaces**

Concluída. Configuração inicial do projeto mobile com Kotlin e Jetpack Compose, estruturação da navegação e desenvolvimento das primeiras interfaces, incluindo login, dashboard, listagem e perfil do aluno.

**Sprint 02 — Gerenciamento, persistência local e classificação inicial**

Concluída. Implementação da persistência local com Room e desenvolvimento das funcionalidades de cadastro, consulta, edição e exclusão de alunos, filtros de busca, checklist de condições e restrições físicas, regras iniciais de classificação e gerenciamento básico de treinos e exercícios.

**Sprint 03 — Inteligência de acompanhamento, acesso multiperfil e arquitetura híbrida**

Concluída. Implementação da Linha do Tempo individual, módulo de anamnese digital, anexação privada de documentos médicos e fotos de comparação, gráficos de evolução, Central de Atenção automatizada com sete regras de triagem, associação de vídeos aos exercícios e periodização hierárquica opcional. O ciclo também antecipou a implementação do sistema de acesso multiperfil (Administrador, Professor e Aluno) e a evolução para a arquitetura híbrida (Room + Firebase Auth, Cloud Firestore e FCM) com otimização de cota e notificações nativas.

**Sprint 04 — Finalização, refinamentos de UX/UI e validação integrada**

Concluída. Entrega do fluxo obrigatório de anamnese padrão no primeiro acesso do aluno com reenvio pelo professor, unificação integral do checklist clínico, gerenciamento CRUD completo do catálogo de exercícios com reprodutor interno de vídeos, prescrição com reordenação e recomendação técnica de frequência, execução de treinos na área do aluno com cronômetro de sessão, rastreamento permanente de cargas numéricas (`kg`), periodização com calendário colorido interativo sincronizado em modo somente leitura com o aluno, extensão completa do Tema Dark com adaptação cromática da logomarca, validação integrada ponta a ponta em 20 evidências e geração do pacote instalável APK.

## Status do projeto

**Sprint 04 concluída — MVP finalizado e validado.**

Todas as funcionalidades planejadas para o acompanhamento clínico, prescrição estruturada de treinamentos, acesso multiperfil, sincronização híbrida em nuvem, experiência visual em Tema Claro/Dark e validação integrada entre dispositivos estão concluídas e empacotadas no APK final de entrega.

## Licença

O **Ícaro's FitCare** é um projeto de uso restrito, desenvolvido no contexto acadêmico e destinado à utilização prevista pelos responsáveis pela solução.

O código-fonte e os demais artefatos do projeto não podem ser copiados, modificados, distribuídos ou utilizados para outras finalidades sem autorização prévia dos responsáveis pelo projeto.

Consulte o arquivo `LICENSE` para obter informações sobre as condições de uso.