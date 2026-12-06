# Ícaro's FitCare

Aplicativo mobile voltado ao acompanhamento individualizado de alunos durante a prática de exercícios físicos, com foco em pessoas que apresentam necessidades específicas, como limitações decorrentes de lesões, condições clínicas ou períodos de recuperação pós-operatória.

## Sobre o projeto

O **Ícaro's FitCare** é uma solução mobile desenvolvida por meio de um projeto de extensão universitária para auxiliar o profissional de Educação Física na gestão integrada de seus atendimentos remotos e presenciais.

A proposta centraliza as informações cadastrais, clínicas e de treinamento de cada aluno, substituindo controles antes dispersos entre planilhas e aplicativos de mensagens. Com acesso multiperfil sincronizado em nuvem e operação offline-first, a solução permite ao profissional planejar programas de treino estruturados, acompanhar a evolução histórica e identificar prioridades de atenção, enquanto o próprio aluno participa ativamente respondendo anamneses digitais obrigatórias, anexando documentos médicos e registrando a execução e evolução de cargas de seus treinos.

## Objetivo

Desenvolver uma solução mobile para Android que facilite o gerenciamento de alunos, a prescrição estruturada de treinamentos e o acompanhamento clínico individualizado, apoiando a tomada de decisão do profissional e a adesão dos atendidos.

## Perfis de acesso e público-alvo

- **Administrador da Plataforma:** gerencia a autorização, o bloqueio em tempo real, o envio de redefinição de senha e o monitoramento de dispositivos das contas profissionais;
- **Profissional de Educação Física:** gerencia alunos, mantém catálogo completo de exercícios (cadastro, edição por toque no card, exclusão e vídeos demonstrativos), cria programas predefinidos na **Biblioteca de Treinos** (fichas `A` a `E`), prescreve treinos no formato compacto recolhível com reordenação fluida, replicação de séries/repetições e **substituição de exercícios por categoria**, estrutura periodização hierárquica interativa, atribui anamneses, registra ocorrências na linha do tempo e monitora alertas da Central de Atenção;
- **Alunos:** visualizam a identificação do seu Personal Trainer responsável no dashboard, preenchem anamneses digitais obrigatórias no primeiro acesso, executam treinos com cronômetro de sessão e opção interativa de **substituição de exercícios**, registram cargas numéricas (`kg`) com gráficos/planilha de evolução, relatam dores durante o treino, consultam sua periodização interativa e anexam exames médicos e fotos de comparação física.

## Principais funcionalidades

- **Acesso Multiperfil e Segurança:** seleção de perfil (Administrador, Professor e Aluno), autenticação independente via Firebase Authentication com fluxo oficial de redefinição de senha, persistência de sessão (*Manter-me conectado*), isolamento de carteira por vínculo profissional, regras granulares no Cloud Firestore (`firestore.rules`) e proteção de credenciais administrativas via `BuildConfig`;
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

## Desenvolvimento

O projeto foi organizado em quatro sprints, com desenvolvimento incremental e acompanhamento das atividades por meio de quadro Kanban (Trello) e versionamento contínuo no GitHub.

### Planejamento das sprints

**Sprint 01 — Estrutura inicial e interfaces**

Concluída. Configuração inicial do projeto mobile com Kotlin e Jetpack Compose, estruturação da navegação e desenvolvimento das primeiras interfaces, incluindo login, dashboard, listagem e perfil do aluno.

**Sprint 02 — Gerenciamento, persistência local e classificação inicial**

Concluída. Implementação da persistência local com Room e desenvolvimento das funcionalidades de cadastro, consulta, edição e exclusão de alunos, filtros de busca, checklist de condições e restrições físicas, regras iniciais de classificação e gerenciamento básico de treinos e exercícios.

**Sprint 03 — Inteligência de acompanhamento, acesso multiperfil e arquitetura híbrida**

Concluída. Implementação da Linha do Tempo individual, módulo de anamnese digital, anexação privada de documentos médicos e fotos de comparação, gráficos de evolução, Central de Atenção automatizada, associação de vídeos aos exercícios e periodização hierárquica opcional. O ciclo também antecipou a implementação do sistema de acesso multiperfil (Administrador, Professor e Aluno) e a evolução para a arquitetura híbrida (Room + Firebase Auth, Cloud Firestore e FCM) com otimização de cota e notificações nativas.

**Sprint 04 — Finalização, refinamentos pós-beta (v1.1) e validação integrada**

Concluída. Entrega do fluxo obrigatório de anamnese padrão no primeiro acesso do aluno com reenvio pelo professor, unificação integral do checklist clínico, gerenciamento CRUD completo do catálogo de exercícios com reprodutor interno de vídeos, **Biblioteca de Programas de Treino** com múltiplas fichas (`A–E`) e backup em nuvem, editor compacto com reordenação fluida, replicação de séries/repetições e **substituição de exercícios por categoria**, execução de treinos na área do aluno com cronômetro de sessão, rastreamento permanente de cargas numéricas (`kg`), periodização com calendário colorido interativo sincronizado com o aluno, refinamento da Central de Atenção, extensão completa do Tema Dark, mecanismo de atualização obrigatória via Firestore, validação integrada ponta a ponta e geração do pacote instalável APK (`v1.1`).

## Status do projeto

**Sprint 04 concluída — Versão 1.1 (MVP) finalizada e validada.**

Todas as funcionalidades planejadas para o acompanhamento clínico, prescrição estruturada de treinamentos, biblioteca de programas, acesso multiperfil, sincronização híbrida em nuvem, experiência visual em Tema Claro/Dark e validação integrada entre dispositivos estão concluídas e empacotadas no APK final de entrega.

## Licença

O **Ícaro's FitCare** é um projeto de uso restrito, desenvolvido no contexto acadêmico e destinado à utilização prevista pelos responsáveis pela solução.

O código-fonte e os demais artefatos do projeto não podem ser copiados, modificados, distribuídos ou utilizados para outras finalidades sem autorização prévia dos responsáveis pelo projeto.

Consulte o arquivo `LICENSE` para obter informações sobre as condições de uso.
