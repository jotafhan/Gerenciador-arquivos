# Ark Gerenciador (v0.22.0)

Esqueleto de um gerenciador de arquivos Android moderno (Kotlin + Jetpack Compose + Material 3).

**Fase 1:** pedir acesso ao armazenamento, navegar por pastas, mostrar/ocultar arquivos ocultos, tema dinâmico claro/escuro.

**Fase 2:** seleção múltipla (toque longo), copiar, mover, renomear, excluir, nova pasta, abrir arquivos em outros apps, busca recursiva, ordenação (nome/data/tamanho) e atalhos de pastas.

**Fase 3:** lixeira (restaurar, excluir de vez, esvaziar), compactar em ZIP, extrair ZIP (toque no .zip ou menu da seleção) e compartilhar arquivos com outros apps.

**Fase 4:** categorias (Imagens, Vídeos, Áudio, Documentos, APKs), analisador de espaço, localizador de duplicados (SHA-256) e detalhes de itens/pastas.

**Tela inicial:** cartões de armazenamento e memória, botões redondos (ferramentas, pastas, mídia), arquivos recentes e menu lateral.

**Apps:** menu lateral com "Aplicativos instalados" (abrir, informações, salvar APK, desinstalar) e "APKs".

**Fase 5:** extrai ZIP, 7z, RAR (RAR4), TAR, TAR.GZ/TGZ, TAR.BZ2, TAR.XZ, GZ, BZ2 e XZ; compacta em ZIP, 7z e TAR.GZ.

**Seleção (estilo MiXplorer):** menu de seleção (Alternar, Inverter, Anterior, Próxima, Apenas arquivos, Mesma extensão, Mesmo tipo, Nenhum, Todos), total de itens e tamanho no topo, ações em ícones (excluir, copiar, recortar, renomear, informações) e menu ⋮ (compartilhar, abrir, abrir com, metadados, compactar, extrair, ocultar, copiar para, mover para, mover conteúdo para cima).

**Grade e favoritos:** visualização em lista ou grade com miniaturas (fotos, vídeos, PDFs, capas de áudio, ícones de APK), barra de ações inferior (buscar, modo de exibição, novo, atualizar, ordenar, selecionar), Favoritos (Fixar/Desafixar) e atalho na tela inicial do Android.

**Compactação (estilo ZArchiver):** diálogo com nome, destino, formato (zip, 7z, tar, tar.gz, tar.bz2, tar.xz), nível, criptografia e senha (ZIP), volumes (ZIP), excluir depois e arquivo separado. Extrai ZIP com senha e em volumes.

**Exclusão:** diálogo de confirmação com tamanho/quantidade e caixa "Mover para a lixeira".

**Desempenho:** listagem e ordenação em segundo plano (uma consulta por arquivo, não por linha), miniaturas em prioridade baixa, buffers grandes ao compactar/extrair, janela de progresso com cancelar.

**Instalar APK:** ao tocar em .apk/.apks/.xapk/.apkm o app pergunta antes de instalar (pacotes de APKs usam o instalador por sessão).

**Ver conteúdo:** abre ZIP, 7z, RAR, TAR e variantes por dentro, com navegação por pastas, abrir/extrair um item e extrair tudo.

**Configurações:** menu ⋮ > Configurações (grade, miniaturas, ocultos por padrão, confirmar instalação, limpar cache).

**Progresso:** janela com barra, tempo decorrido, restante e total estimado; ao ocultar, o progresso fica na barra de notificações (serviço em primeiro plano) e um som avisa quando termina.

**Análise do armazenamento:** varredura animada e resultados em cartões (tipos, grandes, recentes, pastas vazias, temporários/residuais, APKs já instalados, duplicados) com "Revisar e apagar". Também disponível para uma pasta (⋮ > Analisar esta pasta).

**Compactados:** o formato é detectado pelo conteúdo do arquivo (não só pela extensão); ZIP64 e arquivos incompletos têm mensagens claras.

**Abas (guias):** várias pastas abertas ao mesmo tempo (⋮ > Nova guia, ou "Abrir em nova guia" numa pasta selecionada). Cada guia guarda sua pasta, ordenação e arquivos ocultos; copiar numa guia e colar em outra funciona.

**Novo início:** cartão azul com o espaço livre e barra colorida por tipo, Analisar armazenamento, blocos de tamanhos (Vídeos, Compactados, Áudio, Apps, Fotos, Download), pastas recentes e barra de navegação (Pastas, Duplicados, Favoritos).

**Navegador:** guias no topo (⌂ raiz, chips com ✕, ＋), caminho clicável com % de uso, busca no topo; a barra de ferramentas inferior foi removida (os itens foram para o menu ⋮).

**Rede (fase 6):** menu lateral > Rede, ou ⋮ > Rede. Conexões salvas de FTP (com FTPS opcional), SFTP, SMB e WebDAV; senhas guardadas cifradas (Android Keystore). Navegar pelas pastas do servidor, abrir arquivo (baixa para o cache e abre), baixar para uma pasta do celular, enviar, criar pasta, renomear e excluir. Copiar no navegador local e tocar em "Enviar para cá" na tela de Rede envia; copiar na rede e tocar em "Colar aqui" numa pasta do celular baixa. Usa a janela de progresso, o Ocultar e a notificação de sempre.

**Link local (servidor HTTP):** menu lateral > Compartilhar por link local, ou selecione itens e use ⋮ > Compartilhar link local. Liga um servidor só de leitura e mostra o endereço (http://IP:porta/código/), QR code, copiar e enviar o link. Outro aparelho na mesma rede abre no navegador, navega pelas pastas, baixa arquivos (com retomada) ou a pasta inteira em ZIP. O código no endereço muda a cada vez que o servidor liga. Fica ativo em segundo plano com notificação e botão Parar.

**Receber arquivos pelo navegador:** na tela do link local, ligue "Permitir envio pelo navegador" (desligado por padrão). O app gera uma senha de 6 dígitos (dá para trocar) e uma pasta de destino (padrão: Download). O outro aparelho abre a página de envio (link na tela, ou o botão "Enviar arquivos para o celular" na página inicial), digita a senha e envia vários arquivos, com porcentagem. Arquivos de mesmo nome não são sobrescritos (ganham "(1)"). Cinco senhas erradas bloqueiam aquele aparelho por alguns minutos. A senha e os arquivos viajam sem criptografia (http).

**Ícones:** os emojis da interface foram trocados por ícones vetoriais (menus, barras, tipos de arquivo, menu lateral, Início). Se algum símbolo não tiver desenho, o app mostra o emoji como antes.

**Criptografar arquivos:** selecione arquivos (não pastas) e use ⋮ > Criptografar. Cria `nome.ark` ao lado do original (AES-256-GCM, chave derivada da senha com PBKDF2). Para abrir, selecione o `.ark` e use ⋮ > Descriptografar. Senha errada ou arquivo alterado dá erro. Sem a senha não há como recuperar o arquivo. Para pastas, compacte antes.

**Converter imagens:** selecione imagens e use ⋮ > Converter imagens. Formatos JPEG, PNG e WebP, qualidade, lado maior (até 4096, 2048, 1280, 1024 ou 720 px) e opção de apagar o original. Fotos giradas pelo EXIF saem na posição certa.

**Enviar para a rede:** selecione itens e use ⋮ > Enviar para a rede. Escolha a conexão: a tela de Rede abre nela com o botão "Enviar para cá", e você navega até a pasta de destino.

**Telas largas (tablets, 900 dp ou mais):** o Início fica fixo à esquerda e o navegador ocupa o resto; as ferramentas abrem centralizadas, com largura máxima. Em celular na vertical nada muda.

**Sincronizar pasta com a rede:** dentro de uma conexão (Rede), no ⋮ > Sincronizar pasta. Escolha a pasta do celular, a direção (enviar celular → servidor, ou baixar servidor → celular), se inclui subpastas, se "espelha" (apaga no destino o que não existe na origem) e se considera a data. O app compara as duas pastas e mostra um resumo (copiar, já iguais, apagar) **antes de fazer qualquer coisa**; só depois do botão Sincronizar ele copia, com a janela de progresso. Por padrão copia o que falta ou tem tamanho diferente. No servidor não há lixeira; no celular o que for apagado vai para a lixeira do app. Itens que começam com ponto são ignorados.

**Relatório do DAT:** ao salvar, o app mostra a pasta e o nome do arquivo, com os botões Abrir e Copiar caminho.

**Renomear (um ou vários itens):** o ✏️ agora vale para qualquer quantidade de itens selecionados. Escolha a parte a trocar (Nome, Nome completo, Extensão ou Regex), digite o novo valor (a seta do campo mostra os últimos usados) e, se quiser, use as configurações avançadas: MAIÚSCULAS, minúsculas, Capitalizar, remover caracteres e número incremental (formato como `(%01d)`, número inicial, e "Prefixo" para o número vir antes do nome). O número só entra em Nome e Nome completo, quando há mais de um item. Em Regex escreva `padrão/substituição` (ex.: `(\d+)/Foto_$1`). A janela mostra uma prévia dos primeiros nomes. Nome já usado ganha "(1)".

**Checksums:** selecione arquivos e use ⋮ > Checksums. Mostra CRC32, MD5, SHA-1 e SHA-256 (uma leitura só); toque num valor para copiar, ou cole um valor para comparar.

**Verificar ROMs (DAT):** menu lateral > Verificar ROMs (DAT), ou selecione um `.dat`/`.xml` e use ⋮ > Verificar ROMs com este DAT. Confere pelo conteúdo (CRC32 e tamanho), não pelo nome. Lê DAT em XML (No-Intro, Redump, MAME) e no formato de texto do clrmamepro (como os do libretro-dats). ZIP e 7z são lidos pelo índice, sem descompactar. Mostra corretos, com nome diferente (dá para renomear conforme o DAT), desconhecidos e jogos faltando, e salva um relatório `.txt`.

**Assinar APK:** selecione um ou mais `.apk` e use ⋮ > Assinar APK. Assina (v1, v2 e v3) com uma chave RSA criada no próprio aparelho (Android Keystore) e grava `nome-assinado.apk` ao lado do original; "Substituir o original" troca o arquivo. A impressão digital da chave aparece na janela. A chave some se o app for desinstalado.

**CHD (precisa do chdman):** nas Ferramentas de disco há CUE, GDI ou ISO → CHD (ISO com mais de 750 MB vira CHD de DVD), CHD → CUE/BIN ou ISO, verificar e informações do CHD, em lote, com a porcentagem do próprio chdman. O app não traz o chdman. Para ativar:
1. Consiga um `chdman` ARM64 **estático** (sem depender de glibc nem de outras bibliotecas). O do ArkOS costuma ser dinâmico e não roda no Android.
2. Teste no celular pelo adb: `adb push chdman /data/local/tmp/chdman`, `adb shell chmod +x /data/local/tmp/chdman`, `adb shell /data/local/tmp/chdman`. Se mostrar a lista de comandos, serve.
3. Renomeie para `libchdman.so` e envie para `app/src/main/jniLibs/arm64-v8a/` no GitHub. Compile de novo.
Sem o arquivo o app funciona normalmente e os botões de CHD ficam desativados, com um aviso.

**Ferramentas de disco:** menu lateral > Ferramentas de disco, ⋮ > Ferramentas de disco (esta pasta), ou selecione itens e use ⋮ > Ferramentas de disco. Funciona em lote numa pasta (com ou sem subpastas) ou nos itens escolhidos:
- ISO → CSO e CSO → ISO (formato CISO, o do PSP e PS2). Compressão rápida, normal ou máxima. ZSO (LZ4) ainda não.
- Mesclar BINs: se não achar nada, o cartão explica o motivo (sem .cue, BIN que falta, etc.). Junta os BINs de uma CUE (uma faixa por arquivo) num só e recalcula os INDEX. A CUE e o BIN novos ficam na pasta "Mesclado", com o mesmo nome da CUE original.
- Playlists .m3u: acha os jogos de vários discos pelo "(Disc 1)", "(Disc 2)"... e cria a .m3u (de .cue, .chd, .iso, .cso, .pbp ou .gdi). Não sobrescreve as que já existem.
- "Apagar os originais depois" (desligado por padrão, com confirmação) remove o original só depois que o novo arquivo foi criado com sucesso.

**Tamanhos:** Configurações > Tamanhos: tamanho do texto (80% a 160%, vale para o app inteiro) e dos ícones dos arquivos (70% a 160%, inclui a grade). O botão Padrão volta a 100%.

**Abas:** deslizar para a esquerda na última aba abre uma aba nova (na pasta atual). O gesto só existe com duas ou mais abas.

**Abas:** com mais de uma aba aberta, deslizar para a esquerda ou para a direita na lista troca de aba. As abas ficam no estilo sublinhado (a ativa tem uma linha colorida e o ✕), cada uma lembra onde a lista estava rolada, e o app abre onde você parou (no navegador, com as mesmas abas, pastas e rolagem, ou na tela Início).

**Ícone:** ícone próprio (pasta branca com frente verde-limão sobre azul), adaptativo, com versão monocromática para o tema de ícones do Android 13 ou mais novo.

## Compilar na nuvem (GitHub Actions)
1. Crie um repositório no GitHub e envie todos os arquivos desta pasta (inclusive `.github`).
2. Abra a aba **Actions**. O workflow **Build APK** roda a cada push (ou use *Run workflow*).
3. Quando terminar (5 a 10 min na primeira vez), baixe o artefato **app-debug-apk** no fim da página da execução.
4. Descompacte o zip e instale o `app-debug.apk` no aparelho.

## Compilar no Android Studio
Abra esta pasta (*File > Open*), aguarde a sincronização do Gradle e use *Run*.

## Versão assinada (release)
O workflow sempre gera o APK de teste (`app-debug-apk`). Se você cadastrar a chave abaixo, ele gera também o APK assinado (`app-release-apk`).

1. Crie a chave uma única vez, no seu PC (precisa do JDK; ou use Android Studio > Build > Generate Signed App Bundle or APK > Create new):
   `keytool -genkeypair -v -keystore ark-release.jks -alias ark -keyalg RSA -keysize 4096 -validity 10000`
2. Guarde o arquivo `ark-release.jks` e as senhas num lugar seguro (backup!). Sem eles não dá para atualizar o app depois.
3. Converta para texto: no Linux, `base64 -w0 ark-release.jks`; no Windows (PowerShell), `[Convert]::ToBase64String([IO.File]::ReadAllBytes("ark-release.jks"))`.
4. No GitHub: Settings > Secrets and variables > Actions > New repository secret. Crie quatro: `KEYSTORE_BASE64` (o texto do passo 3), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (ark) e `KEY_PASSWORD`.
5. Rode o workflow (Actions > Build APK > Run workflow) e baixe `app-release-apk`.
6. A versão assinada tem outra assinatura que a de teste: desinstale a de teste antes de instalar (favoritos e conexões salvos somem; seus arquivos não).

## Limites da rede
- SFTP não confere a chave do servidor (aceita qualquer uma).
- WebDAV e FTP aceitam conexão sem criptografia (http://, FTP simples); certificados autoassinados são recusados.
- Cada operação abre uma conexão nova (mais simples e segura, um pouco mais lenta ao entrar em pastas).
- Envio sobrescreve arquivos de mesmo nome no servidor; o servidor não tem lixeira.
- SMB usa a biblioteca jcifs-ng (SMB2/3); SMB1 não é suportado. Pastas e aplicativos de rede não aparecem em abas.

## Limites do link local
- Com o envio desligado é só leitura. Com ele ligado, a senha e os arquivos não são criptografados (http).
- Conexão sem criptografia (http); use em redes em que você confia.
- Em Android 15 o serviço de sincronização pode ser limitado a algumas horas por dia.

## Próximas fases
mostrar cartão SD e pendrive, visualizador de imagens e editor de texto, painéis duplos de verdade (dois navegadores lado a lado) em tablets.
