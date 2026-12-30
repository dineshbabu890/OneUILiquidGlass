# Pendências OneUILiquidGlass, a partir do main pós-PR #83

## Atualização — 29/12/2026: módulo ativo, desativado e ativo com as correções (`c3f0387`)

Mesmo coletor do bloco de `1438bf8`: sem música, sem limitação térmica, 10 ciclos, SystemUI reiniciada antes de cada etapa.

| | ativo | desativado | ativo |
|---|---|---|---|
| Central, ciclos: P95 / P99 (ms) | 38 / 61 | **28 / 48** | 36 / 65 |
| Central, média dos 20 % piores quadros (ms) | 32,1 | **21,6** | 34,0 |
| Notificações, ciclos: P95 / P99 (ms) | 18 / 24 | **14 / 18** | 14 / 17 |
| Tela inicial, tudo fechado: CPU da SystemUI | 4,8 % | 0,1 % | 4,5 % |

- ✅ **Diferença do módulo no P95:** central de 23 a 31 para 8 a 10 ms; notificações de 7 a 10 para 0 a 4 ms. Entre as duas coletas também entraram o #267 e a lente v0.71.0, e as condições do aparelho variam: a redução não é toda atribuível às correções.
- ☐ **Não é 1:1.** A central ainda tem 8 a 10 ms a mais no P95 e a tela inicial, 4,5 pontos de CPU (captura de 8 Hz).
- **Onde está o resto (perfil de `c3f0387`):** `onPreDraw` do módulo, 3,4 % da thread principal, em quatro rotinas (`HeadsUpHooks$State` 1,2 %, `QuickSettingsEdgeLight` 0,9 %, `NotificationCompactIconHooks` 0,6 %, relógio 0,6 %); gancho global de `ComposableLambdaImpl.invoke`, 1,0 %, o maior individual; o resto, abaixo de 0,6 % cada.
- **Próximos candidatos, em PR separado:** não executar as rotinas das notificações quando só a central está visível; restringir o gancho de `ComposableLambdaImpl.invoke` aos blocos dos botões. Ambos mexem em quando o visual é aplicado e precisam de validação visual.

## Atualização — 29/12/2026: `DebugCallers` no Galaxy (`c3f0387`, lente v0.71.0)

Quatro etapas na mesma execução, sem música, sem limitação térmica, 10 ciclos da central.

| | antigo | novo | antigo | novo |
|---|---|---|---|---|
| P95 / P99 (ms) | 40 / 65 | 40 / 61 | 40 / 57 | 34 / 57 |
| Média dos 20 % piores quadros (ms) | 38,8 | 34,4 | 37,0 | 30,8 |
| CPU da SystemUI | 34,5 % | 30,3 % | 33,5 % | 31,9 % |

- ✅ **`getCallers`:** de 5,9 % da thread principal para zero.
- **Ganho pequeno:** a média dos piores quadros cai nas duas comparações; o P95 só em uma. Jank sem melhora (26 / 27 / 32 / 33 %).
- **Imagem:** fotos paradas da central sem diferença visível entre as etapas. Não cobre a animação.
- **Resto do módulo no perfil novo:** rotinas próprias e o que elas chamam, 14 %; ponte do LSPosed, 5 %, espalhada por mais de vinte ganchos, nenhum acima de 1 %.
- **Leitura errada do perfil:** `reconcileCentralChroma` aparece com 8 % na primeira etapa, com a animação do painel abaixo de `QsBackdrop.ink`, que só lê um campo. É pilha trocada, não custo.
- ✅ Repetição com o módulo desativado: bloco acima.

## Atualização — 29/12/2026: custo por gancho na central (`1438bf8`)

Quatro etapas, `debug.oulg.qsdeopt` 0 / normal / 0 / normal, com a pilha completa de cada amostra. Waze e Android Auto estavam rodando e houve mídia tocando em parte da coleta: os números absolutos não se comparam com os blocos abaixo.

- **Desotimização: descartada como causa.** Etapas a 120 Hz com P95 de 31 ms (normal), 32 (reduzida) e 31 (normal); fotos iguais e mesmos contadores de ganchos. A primeira etapa (reduzida) saiu a 60 Hz e não é comparável. O padrão não muda.
- **`Debug.getCallers`: 9,6 % da thread principal.** O `View.setRequestedFrameRate` da Samsung grava um log com a pilha a cada desenho do Compose. O LSPosed intercepta esse rastreio e o encarece; sem o módulo eram 2,8 %, noutra coleta.
- **Rotinas do módulo e tudo o que chamam: 18 %.** `HeadsUpHooks$State.onPreDraw` 4,9 %, `QuickSettingsEdgeLight.refresh` 2,5 %, relógio 1,9 %, `NotificationCompactIconHooks` 1,4 % (parte é a própria medição, ligada no perfil).
- 🔧 **`DebugCallers`:** a SystemUI recebe texto vazio em `getCallers`; só a parte `caller=` dos logs muda. É um gancho num método do framework, restrito à SystemUI. `debug.oulg.callers=1` mantém o original.
- 🔧 **`NotificationIconTreatment`:** a busca da entrada criava exceções para métodos que este firmware não tem (~0,9 %).
- 🔧 **`ClockSettings.value`:** o texto da preferência era validado com `BigDecimal` a cada quadro da janela; agora só quando muda (~0,6 %).
- ✅ `DebugCallers` medido: bloco acima. O resto do custo está espalhado: ponte do LSPosed nos ganchos de desenho do Canvas e do Compose, e os `onPreDraw`.

## Atualização — 29/12/2026: módulo ativo, desativado no LSPosed e ativo (`1438bf8`)

Sem música, sem limitação térmica, 10 ciclos, SystemUI reiniciada antes de cada etapa.

| | ativo | desativado | ativo |
|---|---|---|---|
| Central, ciclos: P95 / P99 (ms) | 57 / 85 | **34 / 53** | 65 / 81 |
| Notificações, ciclos: P95 / P99 (ms) | 25 / 34 | **15 / 20** | 22 / 31 |
| Tela inicial, tudo fechado: CPU da SystemUI | 7,5 % | 3,7 % | 4,6 % |

- **Correção:** a central não é lenta só pela Samsung. Sem o módulo, o P95 cai de 57 a 65 para 34 ms. A comparação com a chave desligada escondia isso, porque os ganchos continuam instalados.
- **Onde:** nos mesmos ciclos, a thread principal gasta 3,9 bilhões de ciclos de CPU com o módulo e 2,5 sem. Recomposição de 142 para 216 ms e desenho de 134 para 208 ms no trace. Os trechos medidos do módulo explicam só parte; os ganchos do Compose não têm medição própria.
- **Suspeito, não provado:** `ComposableLambdaImpl.invoke` tem gancho global e `deoptimizeMethod`; `BasicText` e construtores secundários também são desotimizados. `QsDeopt` previa um A/B que não foi feito.
- ✅ **Captura (`GridReducer`, segunda etapa):** CPU da SystemUI com tudo fechado de 12,7 para 7,5 e 4,6 %; `oulg-shadetone` de 7,3 a 7,7 para 1,7 e 1,1 %. Execuções diferentes.
- ☐ **Próxima medida:** `debug.oulg.qsdeopt=0` contra o normal, conferindo se os ganchos ainda disparam, com amostras completas da pilha.

## Atualização — 29/12/2026: conversão de cor da captura compartilhada

- **Causa:** no perfil do Galaxy, `Bitmap.getPixels` é ~90 % de `ShadeTone.grid`: converte para sRGB os ~70 mil pixels de cada captura, 8 vezes por segundo, só para descobrir que nada mudou.
- 🔧 **`GridReducer`:** compara os bytes brutos do bitmap e converte apenas as linhas entre a primeira e a última que mudaram. Mesmo resultado bit a bit em teste, com bitmaps sRGB e P3 reais. No computador, 0,02 ms para ler bruto contra 1,4 ms para converter.
- **Cadência mantida em 8 Hz.** A redução para 2 Hz com a tela parada (R5f) foi retirada no R5g porque a amostra passava dos 250 ms de validade; não repetir.
- ✅ **Medido:** bloco acima.

## Atualização — 29/12/2026: mesma coleta com `EdgePrograms` (`2de215d`)

Sem música, sem limitação térmica, 8 ciclos. SystemUI reiniciada antes; 8 cartões por abertura, contra 12 na coleta anterior.

| | ligado | desligado | ligado |
|---|---|---|---|
| Notificações, ciclos: P95 / P99 (ms) | 25 / 34 | 21 / 24 | 25 / 32 |
| Central, ciclos: P95 / P99 (ms) | 61 / 85 | 61 / 73 | 57 / 73 |
| Tela inicial, tudo fechado: CPU da SystemUI | 12,7 % | 1,4 % | 12,8 % |

- ✅ **Notificações:** o vidro acrescentava 23 a 28 ms ao P95; agora 4 ms. Parte vem de haver menos cartões, então o custo por cartão é a comparação justa: criação mais primeiro desenho de 2,8 para 1,0 ms (`glassDraw` de 1,18 para 0,11 ms), numa abertura de cada trace.
- ✅ **`shade`:** picos de 5,5 a 13,6 ms para 3,4 a 7,4 ms por abertura (busca única do cabeçalho; a SystemUI recém-iniciada pode contribuir).
- **Imagem:** capturas paradas das notificações e da central sem diferença visível no material. Não cobre a animação.
- ☐ **Central:** sem melhora, e igual com o vidro desligado. Falta separar os ganchos do módulo do código da Samsung.
- ☐ **Tela inicial:** a captura de 8 Hz continua (`oulg-shadetone` 7,3 a 7,7 %).

## Atualização — 29/12/2026: vidro ligado, desligado e ligado na mesma execução (`e5a7b7a`)

Sem música, sem limitação térmica, 8 ciclos por cenário. Os ganchos continuam instalados com a chave desligada: mede o vidro, não a ausência do módulo.

| | ligado | desligado | ligado |
|---|---|---|---|
| Central, ciclos: P95 / P99 (ms) | 61 / 81 | 57 / 77 | 53 / 85 |
| Notificações, ciclos: P95 / P99 (ms) | 53 / 61 | **25 / 30** | 48 / 57 |
| Tela inicial, tudo fechado: CPU da SystemUI | 11,2 % | **1,0 %** | 11,8 % |

- **Central:** o travamento é o mesmo sem o vidro. O trace mostra recomposição do Compose (até 30 ms), primeiro desenho e a barra de navegação, da Samsung. O papel dos ganchos do módulo com a chave desligada não foi medido.
- **Notificações:** o vidro dobra P95 e P99. A cada abertura os 12 cartões recriam o material no mesmo quadro (96 `GLASS_APPLIED` em 8 aberturas): um desenho de 40 ms, ~2,8 ms por cartão, contra ~0,05 ms de `glassDraw` com o material pronto. `applyShade` soma 10 a 14 ms na abertura.
- 🔧 **`EdgePrograms`:** `new RuntimeShader` recompilava os mesmos programas para cada cartão (0,9 ms cada no computador). Agora são compilados uma vez. Pixels idênticos em teste por `HardwareRenderer`, com cartões intercalados e com uniforms sujos de propósito.
- 🔧 **`HeaderToneController`:** quatro buscas na árvore do painel e oito buscas de id por nome, em cada uma de até seis passagens por abertura, viraram uma busca e ids guardados. Mesmo resultado, na mesma ordem.
- ☐ **Aberto, tela inicial:** a captura de 8 Hz do tom roda com tudo fechado e usa 5,6 a 8,1 % de um núcleo, a maior parte dos ~11 %. Reduzi-la mexe na garantia de tom correto no primeiro quadro; precisa de validação visual.
- ☐ **Falta:** repetir esta coleta com o APK novo.

## Atualização — 29/12/2026: terceira coleta no Galaxy, mesma versão (`e5a7b7a`)

- **Repetição da segunda coleta, sem outra versão instalada:** notificações paradas com 1,7 % e depois 24,8 % de jank; ciclos das notificações 14,1 e 29,2 %; ciclos da central 16,8 e 20,3 %. A variação entre execuções é maior que a diferença atribuída antes às versões. **As melhoras de jank do bloco abaixo ficam sem valor de prova.**
- ✅ **O que se repete:** `oulg-shadetone` em 3,3 % na tela inicial e 2,8 % com a central parada (11,1 e 10,3 % antes de `GridReducer`); tela inicial em 42 e 49 % de CPU, contra 60 % com trace.
- **Aberto:** P99 dos ciclos em 77 a 89 ms nas três coletas. Nos piores quadros, metade do tempo é a thread principal já ocupada antes do quadro. O código medido do módulo passou de 8,3 ms em 4 quadros desta coleta (máximo 31 ms); não explica sozinho o jank, mas só cobre os trechos instrumentados.
- **Inválido:** o teste sem música (a reprodução continuou).
- ☐ **Próxima medida:** chave geral ligada, desligada e ligada na mesma execução, com perfil da thread principal e trace do Perfetto. Os ganchos continuam instalados com a chave desligada: mede o vidro, não a ausência do módulo.

## Atualização — 29/12/2026: segunda coleta no Galaxy (`e5a7b7a`, trace desligado)

- **Parte válida (01 a 06 e 13), música tocando, contra `c0979cd` com trace:** tela inicial 59,8 → 48,6 % de CPU; notificações paradas 122 → 93 %, jank 7,7 → 1,7 %; ciclos da central 126 → 102 %, jank 20,0 → 16,8 %, P95 48 → 42 ms; ciclos das notificações 115 → 92 %, jank 26,9 → 14,1 %, P95 48 → 36 ms. O P99 não melhorou (81 e 89 ms). Correção e trace desligado mudaram juntos: a parcela de cada um não está separada, e o aparelho estava mais quente (SKIN 42 °C contra 37 °C).
- ✅ **`GridReducer`:** `oulg-shadetone` de 11,1 para 3,7 % de um núcleo na tela inicial e de 10,3 para 2,5 % com a central parada; o trace não passa por essa redução.
- **Parte inválida:** 07 a 12, 17 e 18 (limitação térmica: CPU máxima até 1,7 de 4,5 GHz, tela a 60 Hz) e 14 a 16 (tela apagada pelo botão de energia). A comparação com e sem música não existe ainda.
- **Aberto: abrir e fechar.** Nos 20 % piores quadros da central (44 ms em média), 19 ms são espera da thread principal já ocupada antes do quadro e 10 ms são animação. O módulo soma ~0,6 ms por quadro com a central parada, mas em abertura há quadros com 32 a 47 ms de código do módulo e um `applyShade` de 27,5 ms, medidos com o aparelho limitado por calor; na coleta anterior, menos quente mas com trace, o maior `shade` foi 13 ms e o maior quadro, 35 ms. Falta o trace do Perfetto para atribuir o resto.
- **Mídia, código da Samsung:** `WallpaperColors.fromBitmap` leva 21 a 28 % dos ciclos da SystemUI.

## Atualização — 29/12/2026: primeira coleta por função no Galaxy (`c0979cd`)

- **Coleta "depois", sem "antes":** 13 cenários, simpleperf e `Perf`; módulo confirmado como `0.1.135-pr268+gc0979cd533`. Música tocando (SoundCloud) o tempo todo e **`debug.oulg.trace=1` ligado**. Não há comparação direta com a versão anterior, e o laudo original não registra o estado do trace.
- ✅ **O laço de cor não aparece mais:** 0 linhas `QS_CENTRAL_CHROMA_ROUTE` em 15 s com a central parada sobre a tela inicial (sobre o Instagram, 1,8/s); 0 a 30 redesenhos por abertura nos ciclos. Não prova que ele ocorria no travamento relatado.
- **Ainda não aprovado:** abrir e fechar a central com 20 % de jank, P95 48 ms, P99 81 ms; notificações com 27 %; SystemUI com 58–60 % de CPU na tela inicial.
- **Trace, custo próprio do módulo:** `FrameTrace.describe` leva 8,2 dos 12,0 pontos de `State.onPreDraw` com a central parada; `ROW_FRAME` é a linha mais frequente nos ciclos (13 787 em 43 s). Só roda com o trace ligado.
- **Mídia, código da Samsung:** quatro atualizações de mídia por segundo, e cada uma extrai de novo a paleta da mesma capa (`WallpaperColors.fromBitmap`: 16–19 % dos ciclos da SystemUI). Nenhum gancho do módulo está nesse caminho. A onda da barra de progresso é desenhada a cada quadro; é a candidata ao redesenho a ~120 fps com a central parada, sem prova.
- 🔧 **`oulg-shadetone` (7–8 % dos ciclos; 11 % de um núcleo na tela inicial):** a captura compartilhada de 8 Hz era lida duas vezes, tinha todas as amostras ordenadas e era refeita mesmo sem mudança na tela. `GridReducer` lê uma vez, seleciona o percentil sem ordenar tudo e reaproveita o resultado quando os pixels, a geometria e o blur são os mesmos. Igualdade bit a bit com a redução completa verificada em teste; cadência, escala e decisões não mudam.
- ☐ **Falta medir:** a mesma coleta com o trace desligado, com e sem música, e a versão anterior como base.

## Atualização — 29/12/2026: laço de redesenho com a central aberta

- **Relato e evidência:** laudo do dono com `lag-diagnostic.txt`: SystemUI a 180 % de CPU, 1,26 milhão de minor faults em 26 s, 46 % de quadros com jank (P50 29 ms, P95 77 ms). O custo da SystemUI não caiu quando o Instagram caiu para 8–32 %. A coleta não tem CPU por thread nem framestats: não atribui custo a funções.
- **Defeito encontrado no código, reproduzido em teste no host:** o vigia de cor do QS compara a rota com cada contêiner a cada 33 ms. Um contêiner vinculado que não é desenhado (outra página do paginador, por exemplo) nunca fica igual, e cada amostra redesenhava **todos** os contêineres e gravava uma linha `QS_CENTRAL_CHROMA_ROUTE` enquanto a central ficasse aberta. Introduzido em #257 (`5936336`), ampliado em #258 (`61e2dbf`). No teste: 300 amostras, 300 redesenhos de um contêiner que já estava certo.
- 🔧 **Correção (`ChromaRedraw`, APK-only):** só o contêiner desatualizado é invalidado, na hora, com até 4 repetições espaçadas. Troca de cor (sRGB/P3/HDR) continua chegando a todos na mesma amostra. Shader, uniforms, cadência de 33 ms e tolerância não mudaram.
- 🔧 O laço podia mascarar um bloco sem região própria cujo detalhe em pop-up some por alfa: agora ele é regravado uma vez, no quadro em que deixa de ser coberto.
- 🔧 `P3DisplayProbe` guarda os `Method`/`Field`; os valores seguem lidos a cada amostra.
- **Instrumentação:** `QS_COLOR_WATCH` (uma linha por abertura: amostras e redesenhos); `debug.oulg.perf=1` ganhou `qsEdgeRefresh`, `qsOptics` e `cardHeight`.
- ☐ **Sem prova física:** falta confirmar que o laço ocorria no Galaxy durante o travamento, quanto do custo era dele, e o antes/depois de desempenho e de imagem.
- ☐ **Suspeitos não alterados, à espera de medida:** remedição dos cartões em `CardHeightHooks` (#261, #264); dois vigias de cor simultâneos com a central aberta (~60 consultas/s ao SurfaceFlinger); alocações por quadro em `State.onPreDraw`; captura a 8 Hz do `CaptureHub`.

## Atualização — 28/12/2026: cartão sem desfoque ao puxar a central sobre o bloqueio

- **Evidência:** quatro capturas do dono (18:35): cartão com vidro desfocado em repouso; durante o arrasto lento, sem desfoque algum sobre o papel de parede ainda nítido; no fim, correto sobre o painel desfocado.
- **Causa (lida em código; sem log desta captura):** o cartão passa à superfície da central assim que o blur nativo do painel passa de 4 px (`LockedShadeTone.PULL_RADIUS`). Nesse instante perde a região própria (`kgblurradius`) e o disco da lente do bloqueio (`sf.kgcore`/`sf.kgcorecap`), e o cartão da central não tem região (`semradius=0`): depende do blur do painel, que no começo do arrasto é quase zero.
- 🔧 **Correção (APK-only, `LockedPullBlur`):** enquanto o painel não alcança o desfoque do bloqueio, a região do cartão fornece a diferença, em quadratura e no mesmo quadro do painel; chega a 0 com o painel aberto. Vale também ao recolher e ao cancelar o gesto. Sem mudança em `sfhook/`.
- ❌/🔧 **1ª versão no Galaxy (28/12, APK do PR #263):** início do arrasto corrigido, mas o cartão ainda perdia desfoque no meio. Medido nas capturas, contra o papel de parede em repouso: o painel em trânsito não é um desfoque puro, deixa passar imagem nítida (8 % desfocado com σ 4, 73 % com σ 22, 96 % com σ 27; parcela ≈ raio/raio final). A região saía quando o raio bastava, com 27 % de imagem nítida ainda visível. Agora ela só sai quando essa parcela acaba. O raio de cada captura é inferido do σ, não lido em log.
- ❌/🔧 **Retorno de 19:31 (28/12):** "continua o problema". Nas duas capturas o desfoque do cartão está presente (textura fina 0,19 e 0,21) e o painel é o mesmo, mas o corpo cai ~13 níveis. Contra o papel de parede: cerca de +12 na superfície do bloqueio, −1 na da central, também nas capturas de 19:07 e com a central aberta. Causa: o clareamento do corpo é do material do bloqueio no compositor (`kgflat`/`kglevel`, ou `kcveil`/`kclift` no Clear Glass) e saía inteiro no quadro da troca de superfície. A 3ª versão repetia esse clareamento pela mesma fórmula (`LockedPullBody`) e o retirava com o blur do painel, até 0 na central aberta.
- 🔧 **Pedido do dono (28/12):** a central sobre o bloqueio usa o mesmo clareamento das notificações do bloqueio, do puxão até aberta, no lugar do `shadebodylift` (que segue valendo só na central desbloqueada). O limite de `shadecap` para texto claro não se aplica ali, como já não se aplica no bloqueio. Ao desbloquear com a central aberta, passa ao brilho próprio dela em transição.
- **Limites:** só no caminho do drawable (`shadeblurpath=1`, padrão) e fora do modo `liveblur`; com `panelblurcap=0` não há compensação. O contorno continua trocando para os da central no início do gesto; a refração do bloqueio também sai ali.
- ❌/🔧 **Retorno de 20:33 (28/12):** ao tocar no cartão a lente inteira some (desfoque, refração, brilho e borda), e no arrasto há um pisca. Medido: o toque escala a linha a 0,99 nos dois eixos; no bloqueio qualquer linha com escala fora de 1 ± 0,005 ficava com a região do compositor em alfa 0 (`ROW_STACKED`), regra escrita para a fatia de um grupo fechado. Agora só perde a região o filho de grupo ou, fora da central, a linha espremida em um eixo só (`Eligibility.suspendScaled`). O pisca do arrasto é atribuído à mesma regra por inferência: a captura enviada como sendo do instante exato mostra a lente intacta. Corrigida também a troca de caminho de blur (e a recriação do material) de um cartão ainda em estado heads-up quando o puxão começa (`Eligibility.shadeDrawable`).
- ❌/🔧 **Retorno de 20:44 (28/12, `28c820c`):** num ponto do arrasto, corpo e borda clareiam de repente. Medido antes/depois: mar escuro de cerca de +2 para +12, camisa clara de cerca de +10 para +6, borda mais larga e difusa. É a troca para a superfície da central: a luz em Java é uma só para o cartão, a do compositor é por pixel, então nenhum ajuste iguala as duas. Agora não há troca: o cartão mantém a lente do bloqueio até a central aberta sobre ele (`LockedShadeTone.holdsLock`). Substitui, nesse trecho, a decisão da Rodada 11 de igualar à central desbloqueada. O player de mídia não muda.
- ✅/❌ **Retorno de 21:05 (28/12):** lente no toque confirmada. O degrau do arrasto continuava, com os mesmos níveis de 20:43: em `16f4ff2` a lente mantida exigia o compositor como único dono da borda, e `kgsharedoptics` (padrão 1) divide a borda com o Java, então ela nunca entrava. 🔧 Agora o cartão mantido resolve tudo como cartão do bloqueio (barra e linha), seja quem for o dono da borda.
- ✅/❌ **Retorno de 21:30 (28/12, `26db4cd`):** degrau do arrasto resolvido; com a central aberta sobre o bloqueio, o vidro quebra. Medido contra a mesma foto: a luz do cartão vaza ~40 px para fora do contorno (+10 níveis junto à borda; plano na captura de 19:07, com cartões sem região própria) e só o traço Java segue nítido. A captura de 21:36, em outro papel de parede, repete o halo (+10 abaixo, +14 à esquerda). Causa (inferida das capturas e do código, sem log): as regiões de blur da janela são desenhadas na ordem da lista e cada uma desfoca o que já está desenhado; o cartão mantido entra antes do painel, que passa por cima da lente. 🔧 `BlurRegionOrder` põe a região do painel em primeiro em `ViewRootImpl.dispatchBlurRegions`, só enquanto há cartão mantido e até o blur do painel sair. Sem esse gancho a lente não é mantida. Log: `BLUR_ORDER hooked=`, `panelMoved=true`.
- ❌/🔧 **Retorno de 21:56 (28/12, `cd0ae73`):** sem mudança. ✅ Causa confirmada no Galaxy: o dump do SurfaceFlinger lista os dois cartões (12 px) antes do painel (38 px, tela inteira). A versão certa estava carregada (`MODULE_IDENTITY match=true`) e o gancho instalado, mas sem nenhum `panelMoved`. Duas explicações, não separadas pelo log: `dispatchBlurRegions` embutido pelo ART em quem o chama, ou o interruptor desligado quando o blur do painel passa por 0 na troca de barra. Tratadas as duas: ordem aplicada também em `getBlurRegionsCopyForRT`, chamadores desotimizados e interruptor religado com o painel. Log por etapa: `BLUR_ORDER active=`, `stage=made|sent panelMoved=`.
- ✅ **Confirmado no Galaxy (28/12, `f625b0c`):** o dono relatou "tudo resolvido": toque, arrasto sem degrau e central aberta sobre o bloqueio sem halo. Sem log desta versão, então não se sabe qual das duas causas do gancho inerte era a real.
- ✅ **Grupos no bloqueio, confirmado no Galaxy (28/12, `0aa34ae`, "tudo perfeito e testado") (gravação de 22:20, 28/12, `f625b0c`; três causas nos quadros e no log):**
  - Toque ou clique no grupo fechado apagava a lente: o cartão visível é o primeiro filho do grupo, e qualquer filho em escala perdia a região. Agora só perde quando a escala difere entre os eixos (a tira sob o cartão).
  - No arrasto os cartões de trás (0,92 x 1,0) ficavam sem vidro e o ganhavam inteiro num quadro ao mudar a barra. A lente agora cresce com a parte já fora do cartão da frente (`Eligibility.childExposure`).
  - A lente do segundo cartão era desenhada sobre a do primeiro. `BlurRegionOrder` ordena os cartões de baixo para cima, depois do painel.
  - Mesma gravação: `stage=made` atua e `stage=sent` nunca é chamado, então o gancho em `dispatchBlurRegions` era inerte por não ser executado.
- ☐ **Não alterado:** ao recolher, um quadro com o contorno do vidro vazio (a região parece sair um quadro depois do conteúdo). O salto de largura dos cartões de trás ao soltar (0,94 para 1,0) vem da linha do SystemUI.
- ✅ **Validação física:** o dono testou a versão `0aa34ae` e aprovou. Desbloquear com a central do bloqueio aberta não é possível no aparelho, segundo o dono.
## Atualização — 28/12/2026: central desbloqueada, refração e contraste

- 🔧 ☐ **Central desbloqueada: refração visível e escurecimento só no painel (28/12):** optics 32 (`srband` 1,0, `sramp` 0,45), cartão a 10 px, troca da tinta antes de escurecer (`ShadeInkPolicy.RESCUE`), escurecimento automático do painel como último recurso (`ShadeNeedDim`), medido sob o texto das notificações. Segunda captura ❌ (borrão acinzentado): optics 33 tira a segunda passada da supressão de estruturas nos cartões e o "Brilho do corpo" dos refrativos desbloqueados. ✅ Contraste adaptativo aprovado. ✅ Corpo aprovado. ❌ Primeira correção da linha grossa sem efeito ; 🔧 causa achada (cobertura do alfa passava de 1 em `exactLight`) e corrigida. Conferir no aparelho: fundo laranja, branco, preto e misto; abertura, fechamento e gesto lateral para o QS sem degrau de brilho entre cartão e painel.

- 🔧 ☐ **Hora, data e ícones de status brancos no branco:** só a operadora acompanhava o fundo no Galaxy. O controlador passa a pintar todas as Views com o mesmo id e inverte os ícones; `headertone` 1 por padrão. A cópia invisível é inferida da árvore. Se a hora seguir branca, conferir `HEADER_INK id=header_clock shown=`.

- ✅ **Cartão claro demais em cena mista (29/12):** cartão sem refração admitida não repetia o escurecimento do painel (1,41× mais claro na captura). Corrigido para todo cartão com região própria. ☐ Com HDR na tela não há escurecimento, por decisão anterior; brilho excessivo nesse caso segue sem medição.

- 🔧 ☐ **Pop-up embranquecido (29/12):** `sf.hclift` e `sf.hcneutral` passam a 0 por padrão (lente v0.71.0); valores salvos continuam valendo.
- 🔧 ☐ **Letra preta em pilha mista (29/12):** com o escurecimento do painel disponível, a letra preta só vale se ler em todas as notificações; senão, abre com letra branca e painel escurecido. O clareamento cinza do cartão sob letra preta foi removido.
- 🔧 ☐ **Letra preta sem necessidade (29/12):** a troca de tinta passa de 2,0:1 para 1,7:1, e o escurecimento do painel começa no mesmo ponto.

## Atualização — 28/12/2026: cor saturada presa nos cartões da central de notificações

- **Evidência:** vídeo do dono (gravação a 120 fps): app laranja fechado com a central aberta; o fundo já é o app escuro e os cartões seguem com luz laranja por ~0,7 s antes de desbotar. Relato adicional: às vezes a cor nunca sai; frequente na Pasta Segura (usuário 150).
- **Causas encontradas no código (`ShadePerceptualPolicy.track`, `CaptureHub`, `HeadsUpHooks`):**
  - a base óptica era comparada só por luminância (`mean`/`p90`): laranja e cinza de mesma luma eram "a mesma leitura" e a cor não saía até fechar a central;
  - fundo que muda a cada captura (vídeo, rolagem) reiniciava o candidato indefinidamente e mantinha a primeira cor;
  - captura indisponível (conteúdo seguro ou falha) mantinha a última cor sem limite;
  - cinco falhas seguidas de captura desligavam a captura até reiniciar a SystemUI.
- 🔧 **Correção (APK-only):** croma entra na comparação; confirmação em 90 ms (ainda duas capturas consistentes) após troca de tarefa ou quando a cor sumiu do fundo, com transição de 120 ms; limite de 900 ms para fundo que nunca se repete; captura recusada solta a cor para neutro (mantém luminância e tinta do texto), na hora se a recusa for por conteúdo seguro, e uma troca de tarefa com a central aberta retoma a captura sem esperar os 3 s; falhas passam a pausar a captura (3 s a 60 s) em vez de desligá-la.
- ✅ **Validação física (PR #259):** o dono confirmou no Galaxy a cor presa como resolvida e testada. Um teste anterior no mesmo dia tinha falhado ("segue com a mesma superfície"); a correção não mudou entre os dois, e sem log não se sabe por quê (módulo antigo ainda carregado é uma possibilidade).
- **Sem prova por log:** que a janela do app da Pasta Segura seja recusada como conteúdo seguro continua inferência. Se a cor voltar a prender, conferir `MODULE_IDENTITY` e `CAPTURE_SECURE`/`CAPTURE_PAUSED`/`CAPTURE_FAILED`.
- **Limite conhecido:** com captura recusada o cartão fica neutro e a tinta do texto continua a da última leitura válida.

## Atualização — 28/12/2026: geometria dos cartões de notificação (`cardminheight`)

- 🔧 **Causa:** o raio da Samsung é constante (~107 px); com 216 px de altura o cartão simples vira cápsula, enquanto o cartão com ação (~320 px) mantém laterais retas.
- ❌ (28/12, Galaxy) Só altura, 104 dp (312 px) com o raio nativo: rejeitada pelo dono, cartões grandes demais. O mecanismo funcionou: altura aplicada, conteúdo centralizado e texto recolhido em duas linhas.
- 🔧 **Raio** `debug.oulg.cardradius` (28,5 dp ≈ 86 px; 0 nativo; era 27), pelo raio máximo do `RoundableState` (`CardRadiusHooks`), de onde saem contorno, recorte e fundo. ✅ Aplicado na central (28/12, Galaxy).
- 🔧 **Altura mínima** `debug.oulg.cardminheight` (80 dp = 240 px; 0 restaura o nativo), aplicada na medida de `NotificationContentView` (`CardHeightHooks`). Raio/altura 0,34, a proporção da referência do dono. A sobra vira margem igual em cima e embaixo.
- 🔧 **Texto recolhido** do template padrão ocupa até 3 linhas em vez de uma; se o template cortar as linhas extras, a linha nativa é mantida (`CARD_HEIGHT_PASS lines=refused`).
- 🔧 Vale para central, bloqueio e pop-up. Layouts personalizados sem o texto padrão mantêm a disposição nativa; o mínimo não se aplica ao resumo de grupo.
- 🔧 **Geometria original logo após reiniciar** (28/12, Galaxy): os primeiros cartões nascem antes de a configuração do módulo chegar. `refreshCardShape` reaplica raio e altura quando ela chega ou muda (`CARD_SHAPE_REFRESH`); os dois controles também passam a valer sem reiniciar o SystemUI. Teste de 28/12, 19:30 (`69ba8b5`): altura ✅, mas "Poweramp" e "LSPosed" ainda com o raio nativo. O laço chamava `applyRoundnessAndInvalidate` na `targetView`; no cabeçalho do cartão ela é uma view comum, a exceção abortava o laço e os cartões seguintes ficavam nativos. Agora usa o setter do próprio `RoundableState` e isola cada falha (`CARD_RADIUS_REFRESH`). ✅ Raio igual em todos os cartões no Galaxy (28/12, 20:49).
- ✅ **Contorno único e fino** (28/12): a linha do módulo ficava ~5 px dentro da beirada e a luz de borda começa nela, dois contornos em 13 px. `edgeLineOuter` leva a linha à beirada, só nas notificações e no cartão ao vivo; player, pílula de ícones e QS inalterados. ✅ Aprovado pelo dono na central (28/12, 21:17). ✅ P3/HDR, fundo claro, bloqueio e pop-up confirmados pelo dono (28/12).
- ✅ **Curva contínua dos cantos** (28/12): o arco de círculo começava de repente (relato do dono). `CornerCurve` desenha a borda com uma superelipse medida na referência; a região de vidro segue circular, ~1 px de diferença sob a linha. ✅ Aprovada pelo dono no Galaxy (28/12, PR #265).
- ✅ **"More notifications" aberto com alturas misturadas** (28/12, Galaxy: 216 e 240 px lado a lado): filhos de grupo estavam excluídos, mas só voltavam ao nativo quando medidos de novo. Agora recebem o mínimo. ✅ Alturas iguais no Galaxy com o grupo aberto (28/12, 19:30). ✅ Grupo fechado ("3 more notifications") com a mesma altura dos demais (28/12, 21:17).
- ☐ **Validação física:** cartões de uma e de várias linhas, expandir/recolher, arrastar, chegada de pop-up, quantidade de cartões no bloqueio e região de blur acompanhando a altura.

## Atualização — 28/12/2026: InstallerX, folha Miuix e blur do cartão

- ✅ (28/12, APK `8395e32`, tema escuro, etapa de preparação) **Vidro na folha de instalação Miuix (`IxSheet`, `IxMaterial`):** a superfície da folha é um `drawRect` opaco com cantos recortados depois por shader; os ganchos só cobriam `drawRoundRect`/`drawPath`, por isso ela ficava nativa. Agora é reconhecida pela geometria e recebe a mesma região do diálogo Material (lente `ix`), película, tinta de texto e ícones, e escurecimento do sistema no lugar do próprio.
- 🔧 **Blur excessivo no cartão Material (`IxLook`, `IxWindows`):** a região do cartão somava o blur externo ao seu (`cardOver`, em quadratura) e o blur-behind do app desfocava antes o fundo que ela amostra. O cartão usa só `ix.blur`; o blur externo é desenhado pela camada do diálogo.
- 🔧 **Botões da folha Miuix gravados no vidro (`IxMaterial.action/engrave`):** mesmo padrão do diálogo Material, sem preenchimento e com as linhas divisórias dele. ❌ Em `8bc394a` só apareciam gravados após um toque (duas cópias da linha durante o fade entre etapas); corrigido depois, ☐ sem nova prova.
- 🔧 **Selos da folha Miuix na tinta do vidro (`IxSheet.badgeText`):** pedido do dono após a captura de 28/12, em que "Identical"/"Xposed" sumiam sobre o verde. Avisos em vermelho de erro mantêm a cor.
- 🔧 **Animações do InstallerX em 1x (`IxMotion`):** a escala reduzida do sistema (0,33x) não vale mais dentro do app.
- ☐ **Prova física:** folha Miuix (botões e divisórias em cada etapa, claro/escuro, abrir, arrastar, fechar, troca de etapa), cartão Material com `ix.blur` padrão, faixa preta no topo da tela, lente `ix` desligada.
- ☐ **Fora desta mudança:** diálogos secundários e pop-ups Miuix seguem nativos.

## Atualização — 26/12/2026: P0 — QS Central Grid (recuperação óptica em Display P3 e HDR)

- 🔧 **Causa raiz confirmada em código (`QsCapsuleOptics`):** com a região SF Profile 3 da grade central (`1344` px em retrato DZIF) suprimida pelo PR #252 para eliminar o clarão de expansão, a grade central depende 100% do AGSL (`QsCapsuleOptics`). Ele desenhava apenas `LiquidGlassShader.SOURCE` com `edgePremulSafe=0` (RGB aditivo acima de alpha), que a composição Display P3 e HDR recorta/esmaga, além de não acompanhar mudanças de `activeColorMode` ou razão HDR/SDR com o QS aberto.
- 🔧 **Implementação restrita à grade central (`QsCentralChroma`, `QsCapsuleOptics`, `QuickSettingsEdgeLight`, `QsBackdrop`):**
  - Preserva integralmente a supressão da região central problemática do PR #252 (`skipCenter`, sem alteração no SurfaceFlinger).
  - Reutiliza `MaterialResolver` e o programa pré-multiplicado compartilhado `LiquidGlassShader.HDR_EDGE_SOURCE` em Display P3 SDR (exposição `1.0`, composição exata sobre `bodyUnder` medido em `QsBackdrop` ou `DEFAULT_UNDER = 1/3`) e HDR (exposição em luz linear `LiquidGlassShader.hdrEdgeGain`, proporcional a `√ratio` com ombro no lado oposto).
  - Mantém `SOURCE` modo 0 inalterado em sRGB SDR e em todas as demais superfícies QS aprovadas (cápsulas superiores, sliders, player de mídia, pop-ups).
  - Monitoramento cromático em tempo real enquanto o QS está aberto (`P3DisplayProbe.activeColorMode` na cadência `ShadeColorReconcile` de 33 ms + `BackdropEvents` kick + `Display.registerHdrSdrRatioChangedListener` na API 34+) com invalidação seletiva apenas do nó da grade central (`invalidateCentralGridNodes`).
  - Instrumentação: `QS_CENTRAL_CHROMA_ROUTE` e `QS_CENTRAL_OPTICS_DRAWN` (rota cromática efetiva, programa AGSL, exposição, `under`, parâmetros ópticos e estado `centerRegionSuppressed`).
  - **Refração espacial real:** ausente na grade central enquanto a região SF Profile 3 permanecer suprimida (0 px de deslocamento de backdrop no caminho APK-only). A recuperação é estritamente de iluminação óptica, bisel, contorno, Fresnel e profundidade pré-multiplicada/HDR.
- ✅ **Validação física e merge do PR #257 (`5936336`, Galaxy S25 Ultra DZIF, PID `20921`):** grade central aprovada como padrão em sRGB SDR (`mode=7`, `program=SOURCE`) e Display P3 SDR (`mode=9`, `program=HDR_EDGE_SOURCE`, `exposure=1.0`, `measuredUnder=true`, `centerRegionSuppressed=true`, `centerBridgeActive=false`), incluindo transição automática `mode=9 -> mode=7` em wallpapers rotativos da lockscreen.
- 🔧 **Cápsulas de container QS (Wi-Fi, Bluetooth, Quick Share, Home) em P3/HDR:** rota `HDR_EDGE_SOURCE` e reconciliação dinâmica estendidas para todos os containers QS não-popup (`QsLayerIsolation.isChromaContainer`), preservando sliders (`slider`), player de mídia (`media-active`/`media-empty`) e pop-ups intocados, bem como `skipCenter` restrito à grade central. Instrumentação `QS_CONTAINER_OPTICS_DRAWN`.
- ☐ **Validação física pendente (novo PR):** simetria direcional Wi-Fi/Bluetooth e cápsulas Quick Share/Home em Display P3 SDR e HDR real (`hdrRatio > 1.01`), troca de espaço de cor em Instagram com QS aberto e confirmação de ausência de regressão em sliders, mídia e notificações.

## Atualização — 26/12/2026: Relógio da lockscreen (AOD `8.9.68.10` / `896810000`)

- 🔧 **P0.1 Compatibilidade dual AOD (`896703000` + `896810000`):** admissão explícita por `ClockContract.AodVersionProfile` na SystemUI e no Dressroom; versões desconhecidas e fábrica (`896590000`) mantidas em fallback OEM.
- 🔧 **P0.2 Preflight, diagnóstico e rollback transacional:** eliminados retornos silenciosos em `ClockHooks`, preflight obrigatório antes do registro de hooks, rollback integral em falha parcial e isolamento por capacidade opcional.
- 🔧 **P0.3 Lifecycle e recuperação:** suporte a desconexão, reconexão no mesmo `ClassLoader`, substituição de `ClassLoader` com `dispose()` da geração anterior sem duplicação de hooks e proteção `ownsClockBody() -> canDrawGlass()` contra supressão de blur OEM sem caminho válido de desenho.
- 🔧 **P1 Observabilidade no painel (`ClockSheet` / `ClockStatus`):** versão do AOD, compatibilidade por capacidade, motivo de fallback, diferenciação de relatório ausente/obsoleto/vinculado sem draw/confirmado, isolado da SystemUI frente ao Dressroom.
- ✅ **Validação física no Galaxy S25 Ultra (DZIF, AOD `8.9.68.10`, sem downgrade):** aprovada pelo dono no PR #256 (`00fda3758a`).
- 🔧 **Review P2 (cleanup de `ViewTreeObserver` em `Binding.dispose()`):** listeners de pré-desenho e attach removidos no descarte da geração antiga e callbacks inativos bloqueados de alterar `LockLayout`.
- ☐ **Validação física em AOD `8.9.67.3` (`896703000`):** coberta em host por fixtures de contrato/lifecycle; sem reteste físico no aparelho atual (não fazer downgrade).

## Checklist vigente — 30/10/2026, após merge do PR #111

Fonte: checklist acumulado neste documento, lista consolidada do PR #95 e
confirmação do usuário no Galaxy S25 Ultra DZIF após o PR #111. A atualização
preserva o histórico abaixo. **✅** confirmado visualmente/funcionalmente no
Galaxy; **🔧** implementado no código, sem prova física de todos os cenários;
**☐** pendente de implementar, testar especificamente ou medir. Um relato geral
de estabilidade não encerra automaticamente testes específicos de Theme Park,
notificações personalizadas, live updates ou traduções.

### Central de notificações e pop-ups

- ✅ Vidro das notificações em fundos claro, colorido e preto com Theme Park ON
  (aceitação física anterior, estética aprovada).
- ✅ Fantasma após gesto horizontal cancelado não reproduzido após PR #87;
  manter monitoramento de regressão.
- ✅ `shadelightglass` independente, inclusive o caso de `shadeblur=0`
  confirmado após PR #85.
- 🔧 `shadedarkglass` independente; a correção pós-#95 aplica opacidade acima
  do valor nativo 0.14, mas ainda falta validar visualmente a faixa completa.
- 🔧 `SHADE_LAYER_UPDATE/DRAW`, origem da camada opaca e rota
  `BAR_SHADE_LOCKED` instrumentadas; falta evidência física decisiva.
- 🔧 Rampa de véu e tinta do heads-up de 180 ms, tratamento de cancelamento e
  amostragem acelerada implementados; **sem crossfade visual confirmado**.
- ☐ Corrigir atraso e mudança abrupta nas duas direções branco/colorido no
  pop-up e medir início, quadros visíveis e P95 de latência.
- ☐ Theme Park OFF: confirmar ausência de perda intermitente de vidro,
  sobreposição cinza/roxa ou regressão após chegada de notificação ao vivo.
- ☐ Distinguir a causa de instabilidade de notificação comum versus live
  update; o código compartilha rotas, não há prova de causa única.
- ☐ Validar notificações customizadas `RemoteViews`, incluindo Drogasil,
  com texto, fundo e camadas próprios.
- 🔧 Toast (T1, laudo 02/11): vidro aplicado na saída de
  `ToastFactory.createToast`, antes de `ToastPresenter.show`; causa comprovada é
  a falta de composição no toast nativo (fade de ~100 ms é nativo). Sem
  workaround de “rebuild”, não comprovado. Opt-in `surface.toast.enabled`,
  desligado por padrão. ☐ validar no Galaxy (cópia 4×, outro app, cancelamento).
- 🔧 Live updates não-mídia: pílula (L1, `setChipBg`) e cartão expandido (L2,
  `changeCardBg`/`setBlurBG`/`updateItemBg`) com vidro desde o bind e após cada
  writer; Now Bar da lockscreen (L3, plugin AODService, uma instalação por
  classloader) em `NowBarOngoingCardView`. A mídia usa caminhos separados:
  cartão da pilha e cápsula compacta da Now Bar; a mídia expandida e o AOD
  permanecem nativos.
  Opt-ins `surface.liveactivity.enabled` e `surface.nowbar.enabled`. Detalhes,
  limitações e roteiro físico: [live-toast-dzif.md](live-toast-dzif.md).
  ☐ validar no Galaxy, inclusive mídia simultânea como testemunha de regressão,
  Now Bar com container CardView (`NOWBAR_NATIVE reason=…`) e AOD/doze.
- ☐ Pós-PR #116 (02/11, físico): nenhuma das quatro superfícies mostrou vidro.
  🔧 corrigido em seguida (capability de blur, fill real do L2, camada no
  CardView do L3); ☐ repetir `docs/live-toast-dzif.md` no Galaxy.
- ☐ Pós-PR #117 (03/11, físico): superfícies visíveis, material não convincente;
  🔧 curva neutra, fill estável e região do L2 sem cor sobreposta; ☐ repetir no Galaxy.
- 🔧 Mídia na central, na pilha de Live Updates e na cápsula compacta da Now Bar
  implementada; ☐ validar as transições e os gates no Galaxy S25 Ultra DZIF.
  A mídia expandida da tela de bloqueio permanece nativa. O player ativo de
  Quick Settings usa hook experimental separado, com propriedade própria de
  depuração e validação visual pendente; o controle de capa do app não o altera.

### Central de Controle / Quick Settings

- 🔧 `panelblurcap` e `panelnativegray`: desfoque e véu nativo independentes,
  ainda pendentes de teste comparado Theme Park ON/OFF.
- 🔧 `panelcolor`: tint RGBA separada para fundo do painel, sem alterar shade.
- 🔧 `qs.lightglassopacity`/`qs.lightglasscolor`: controle da cápsula no
  fundo claro; falta cobertura de toda a faixa e combinações de opacidade.
- 🔧 `qs.lightoptics` e `qs.glint`: ganho óptico claro e reflexo extra
  separados; confirmar em físico remoção da linha dupla sem perder borda boa.
- ✅ Paletas claras/coloridas, cores RGBA de discos, ícones ON/OFF e
  preenchimentos de brilho/volume operam no aparelho com configurações do usuário.
- ✅ Cobertura visual dos 15 controles pequenos e adaptação de ícones sem disco
  no build após #111, conforme relato final do usuário.
- ✅ Wi-Fi, Bluetooth e Quick Share: glifo e disco das cápsulas grandes mudam
  juntos, inclusive com QS aberto sobre troca de aplicativo.
- ✅ Abertura direta, shade→QS e cenas clara/colorida/escura sem regressão
  funcional de paleta/ícones no build atual.
- ✅ Geometria, tinta e ícones dos sliders aprovados em uso normal pelo usuário.
- 🔧 Recorte defensivo de brilho/volume próximo de zero e no final implementado;
  ☐ testar separadamente 0/1/4/5/50/99/100%, duas orientações e ausência
  de disco residual/arte cortada.
- ☐ Ícones de brilho/volume com Theme Park OFF: comprovar legibilidade em
  todos os extremos, independentemente do fill.
- 🔧 Captura de `PainterNode` do cabeçalho; ☐ confirmar individualmente
  relógio, lápis, energia e engrenagem, com opção distinta dos tiles quando
  necessário.
- ☐ Player de mídia **vazio**: glifos brancos continuam pouco legíveis em
  fundo branco. Preservar player ativo, capa e comandos já aprovados.
- 🔧 Fase de transição QS de 120 ms implementada; ☐ crossfade real em
  disco/cápsula/ícone/slider e redução do atraso de captura→quadro visível.
  **QS113 (31/10):** 🔧 confirmação rápida após troca de tarefa, fade
  compensado pela escala (~165 ms visíveis em 0,35× e 1×), interpolador linear
  sob o smoothstep e retarget sem salto; ☐ vídeo 1×/0,35× e trace no Galaxy
  (ver seção QS113 abaixo).
  **QS114 (31/10, revisão pós-merge):** 🔧 exigir duas amostras espacialmente
  consistentes para o caminho rápido, restringir prioridade aos eventos de
  foreground e fallback controlado após falhas repetidas de captura na QS aberta;
  ☐ CI e validação no Galaxy (cenas mistas, eventos duplicados, apps seguros).
  Crossfade aprovado em código, ainda sem prova física de 165 ms.
- ☐ Revalidar brilho/reflexo do canto superior esquerdo em fundo claro e
  padrões estéticos, preservando o aspecto aprovado no colorido.
- ☐ Experimento Quick Share grande versus pequeno (owner, modelo e estado):
  histórico opcional para cobertura estrutural, sem reabrir bug visual resolvido.
- 🔧 Propagação ao vivo de configuração, invalidadores e snapshots do provider;
  ☐ medir latência de cada preferência até o pixel visível.

### Aplicativo, diagnósticos e validação

- 🔧 **Lente após reboot físico (02/11, correção de código):** catálogo de
  `sf.qslight` usava `.90`, formato incompatível com a validação de `setprops`;
  agora usa `0.90`. A rota de escrita normaliza decimais legados antes do
  helper, do readback e da adoção, e a interface expõe a falha real em vez de
  apresentar apenas “Sem resposta”. Testes unitários cobrem o catálogo inteiro,
  `.90` e rejeição de entradas inseguras. **☐** validar o novo APK após reboot
  físico + root managerless + ativação. A correlação observada no aparelho com
  `setprop debug.oulg.sf.qslight 0.90` é forte, mas o log anterior não registra
  diretamente o argumento que foi rejeitado pelo app.
- ✅ Color picker HSV/RGBA (matiz, área SV, alpha, hexadecimal) disponível e
  usado pelo usuário; a mistura com o branco abaixo de um alfa baixo é esperada.
- 🔧 Instrumentação `QS_PALETTE_EFFECTIVE`, `QS_TILE_ICON_ROUTE`,
  `QS_SLIDER_GEOMETRY`, `QS_INK_TRANSITION`, camadas shade e `Perf`.
- 🔧 `trace` disponível na inicial e sincronizado com configuração; conferir
  persistência em reinicialização específica se necessário.
- 🔧 Organização nova dos grupos QS e parâmetros de cena na seção da Central;
  controles descontinuados não devem aparecer na UI principal. Rever cobertura
  final por parâmetro e nomes expostos.
- ☐ Página realmente **exclusiva** da Central de Controle: hoje os controles
  estão dentro da página da shade, cujo preview ainda desenha notificações.
- ☐ Previews fiéis dos discos, grade, cápsulas, sliders e painel em fundos
  claro/colorido/preto, além dos previews das demais superfícies relevantes.
- 🔧 Favoritos dentro das páginas de superfície; ☐ atalhos de favoritos
  diretamente na **tela inicial**.
- ☐ Inglês como idioma padrão, português selecionável e strings Android
  traduzidas integralmente (não há recursos localizados completos).
- 🔧 Rótulos principais revisados (`Central de controle` substituiu
  `Controles rápidos`); ☐ auditoria final dos nomes e dependências.
- ☐ Teste A/B **real no Galaxy**: OULG OFF/ON, build atual/candidato,
  abertura/latência P50/P95, FPS/jank, CPU, PSS, captura, aquecimento e
  bateria em duração suficiente. Telemetria deve ficar desligada no ensaio
  principal e ligada apenas na coleta diagnóstica separada.
- ☐ Testes de regressão e build Android/CI do PR atual; Theme Park ON/OFF,
  tela bloqueada, live updates, toque, segurança e SystemUI estável.

O **protocolo de medição Termux** é fornecido diretamente na conversa, não
mantido como um novo documento ou script no repositório. O histórico técnico
abaixo continua válido como registro das hipóteses, logs e PRs anteriores;
linhas antigas pendentes não devem ser interpretadas como regressões atuais.

## QS105 — nova implementação, validação física pendente

- [x] Rota específica de `QuickTileBoxItemLayout`, tinta derivada observável e
  fundo/ícone de `RoundIcon` vinculados por painter e modelo.
- [x] Estado de cena compartilhado QS/shade; atualização por captura aceita e
  recuperação após captura indisponível.
- [x] Rotas nativas de brilho Lottie e volume AndroidView, incluindo contraste em zero.
- [ ] Cobertura visual de 15/15, ausência de flash no primeiro quadro e todos os
  percentuais dos sliders **não comprovadas**. Em 1–5%, a interseção glifo/fill
  continua pendente de implementação geométrica.
- [ ] Demais itens históricos não são encerrados por esta rodada.

Detalhes, ABI verificada, testes e limites: [qs105-semantic-ink.md](qs105-semantic-ink.md).

## PR #103 — ícones da grade e cabeçalho (30/10, pós-merge #102)

- [x] **Evidência do pacote QS #101:** `QS_TILE_ICON_ROUTE_SUMMARY` reconhece
  `ACTIVE`, `IDLE`, `NONE` e o `QuickTileKt` vinculado. Às 00:19:15, dois
  `PainterNode`s ACTIVE têm `canvasPaintCalls=0` e um tem `canvasPaintCalls=1`.
  Os desenhos que não passam por Canvas precisam de tint Compose. Há dois
  `QS_TILE_ICON_INK` de IDLE que mudam de cinza para preto, comprovando que a
  paleta está correta quando o caminho de desenho é alcançado.
- [x] **Correção para pequenos controles:** estende a elegibilidade Compose de
  `ACTIVE` para `IDLE` e `NONE` no fundo claro, usando `tilelightoffink` nos
  dois estados. Exige QuickTile vinculado e filtro neutro (BlendMode ou
  wrapper nativo com tinta identificável); se filtro for nulo,
  estados IDLE/NONE exigem também `VectorPainter` verificado. Bitmap, arte
  colorida, contexto sem modelo e fundo escuro preservam a renderização nativa.
  Restituição do filtro anterior é por draw, incluindo `null`. Um evento
  `QS_TILE_DRAW_RESULT` por estado agora diagnostica também ícones IDLE/NONE.
- [x] **Cabeçalho:** captura provenance dos PainterElements criados dentro do
  `SecQuickSettingHeader` e conserva o vínculo com PainterNodes. Usa a decisão
  própria de luminosidade do cabeçalho (`level(true)`) e só altera filtro
  neutro ou VectorPainter sem filtro. Registra `QS_HEADER_ICON_CAPTURE` e
  `QS_HEADER_ICON_ROUTE` (outcome de cada draw) sem coletar texto ou conteúdos.
  O filtro original é restaurado após cada desenho. Ícones sem vínculo ficam
  intocados: o log físico indicará se os três botões estão nesta rota.
- [ ] **Validação física ainda necessária:** instalar APK do PR #103 após merge,
  confirmar `QS_TILE_COMPOSE_FILTER_READY`, `QS_TILE_COMPOSE_FILTER applied=true
  state=IDLE|NONE`, `QS_HEADER_ICON_CAPTURE`, `QS_HEADER_ICON_ROUTE` e verificar
  visualmente os 15 ícones no fundo branco, editar/desligar/configurações,
  transição direta/lateral, fundo colorido/escuro, slides 0–100%, mídia tocando,
  notificações e pop-ups. O pacote anterior era do #101 e não comprova o #102.

## Rodada pós-PR #101 (30/10, 00:18–00:22, DZIF, Theme Park ON)

- [x] **Falha de reflexão confirmada, sem filtro efetivo:** `OULG_QS101_20261030_001851`
  registra `QS_TILE_COMPOSE_FILTER_UNAVAILABLE error=NoSuchMethodException`
  em `ColorFilter.Companion.ColorFilter(long,int)` às 00:18:30; o primeiro draw
  elegível registra `QS_TILE_COMPOSE_FILTER_UNAVAILABLE_DRAW` às 00:19:15.
  Essa ABI não existe no Compose otimizado da SystemUI testada. Nenhuma tinta
  foi aplicada pelo caminho Compose do PR #101. Wi-Fi continua branco no disco
  preto pela rota Canvas; Bluetooth e Quick Share continuam sem glifo visível.
- [x] **Duas aparências na mesma entrada direta branca:** 00:21, capturas
  `85596.png` e `85598.png`. Os contornos e a área clara do vidro variam, bem
  como a tinta do cabeçalho (preto numa, branco na outra), sem alteração do
  perfil pelo usuário. A variação da lente não decorre só da falta dos glifos.
- [x] **Transição relevante para o contorno:** a entrada direta publicada no
  log costuma ir de `UNKNOWN/UNKNOWN` para `LIGHT_SCENE/DARK_SCENE` após
  ~170 ms e só depois para `LIGHT_SCENE/LIGHT_SCENE` (p.ex. 00:21:05–06).
  A borda enviada ao compositor é `92/255` em LIGHT_SCENE (`qs.lightoptics=.36`)
  e `255/255` quando a abertura ainda está UNKNOWN ou foi classificada DARK.
  `QS_OPTICS_DRAWN` confirma desenho AGSL; **não prova que o display list foi
  atualizado após uma mudança da cena**. O código só recompunha os scopes e
  invalidava o texto, sem invalidar diretamente cada BackgroundNode óptico.
- [x] **Correção seguinte em código, pendente aparelho:** usar construtor
  `BlendModeColorFilter(long,int[,DefaultConstructorMarker])` via reflexão;
  fallback com `ColorFilter(android.graphics.ColorFilter)` e, por último, a
  Companion. O filtro continua restrito aos painters vinculados a QuickTile
  ACTIVE no LIGHT_SCENE e restaurado após cada draw. Ao mudar a cena, pedir
  redesenho dos BackgroundNodes da lente também, sem alterar as intensidades
  configuradas, nem o recorte dos sliders aprovado no PR #100.
- [ ] **Teste necessário:** verificar `QS_TILE_COMPOSE_FILTER_READY factory=...`,
  `QS_TILE_COMPOSE_FILTER applied=true` nos modelos vinculados, e
  `QS_EDGE_SCENE_REDRAW invalidated>0` após mudança de fundo. Confirmar em
  vídeo/prints se ambas as entradas diretas convergem para o mesmo vidro e
  se cabeçalho/ícones permanecem legíveis no branco. Verificar transição
  lateral, fundo colorido e escuro, notificações, pop-ups e slider 0–100%.


## Rodada pós-PR #100 (29/10, 23:41–23:43, DZIF, Theme Park ON)

- [x] **Sliders confirmados visualmente pelo usuário:** a correção de recorte arredondado
  do PR #100 mantém brilho e volume dentro do trilho em 100%, com geometria contínua.
  Preservar `QsSliderHooks` sem novas alterações nesta rodada.
- [x] **Paleta branca ainda alterna em algumas aberturas:** às 23:41, abertura direta
  mostra Wi-Fi claro com ícone branco e Bluetooth/Quick Share claros com ícones pretos;
  às 23:43, a abertura lateral mostra os três discos pretos, só Wi-Fi com glifo branco.
  O relato anterior de estabilidade total foi corrigido: há variação ocasional da paleta.
- [x] **Log `OULG_QS100_ICONS_20261029_234107`:** entre 23:41:15–23:41:48
  e 23:41:57–23:42:08 a tinta configurada `lightInk=ffffffff` é aplicada ao
  único painter `ACTIVE` que atravessa Canvas (`canvasPaintCalls=1`,
  `native=ff000000` -> `mapped=ffffffff`). Outros dois painters `ACTIVE`
  identificados pelo `QuickTileKt` têm `canvasPaintCalls=0`. Os discos recebem
  `QS_TILE_COLOR applied=ff000000`, mesmo sem ícone visível. O handoff lateral
  continua presente; a captura de cena ocasionalmente começa `UNKNOWN`.
- [x] **Rota de tint Compose do PR #100 não executou no log:** não houve eventos
  `QS_TILE_COMPOSE_FILTER`, apesar de painters elegíveis. A ausência do evento
  de inicialização (antes do log) impede afirmar qual etapa de reflexão falhou.
  Revisão em código separa a escolha estável de `BlendMode.SrcIn=5` da busca
  de getter R8, acha `ColorFilter(long,int)` por assinatura e permite filtro
  temporário em `PainterNode` sem filtro nativo somente para `QuickTile` vinculado,
  `ACTIVE` e `LIGHT_SCENE`. Restaura até o filtro `null` após desenhar.
  Se incompatível, emite `QS_TILE_COMPOSE_FILTER_UNAVAILABLE_DRAW` e deixa nativo.
- [ ] **Ainda requer APK/validação:** conferir `QS_TILE_COMPOSE_FILTER_READY`,
  `applied=true route=unfiltered-quicktile` e ícones brancos visíveis no fundo
  preto em ambas as entradas. Verificar paleta ao abrir direto repetidamente,
  especialmente 100–300 ms de `UNKNOWN`. Fundo colorido, sliders,
  notificações e pop-ups não podem regredir. Rota sem filtro não tem prova
  de monocromia do conteúdo: preservar iconografia colorida caso apareça.

## Validação física PR #99 (29/10, 22:37–22:42, Theme Park ON)

- [x] **Configuração verificada:** JSON `OneUILiquidGlass-ajustes (9)` informa
  `qs.tilelighton=000000`, `qs.tilelightonink=ffffff`, `qs.lightglassopacity=0`,
  `qs.lightoptics=0.36`, `qs.tilelightoff=e8f6f8` e `trace=1`. O disco preto com
  ícone branco é preferência explícita; não substituir cores ou defaults.
- [x] **Handoff ocorreu, mas não encerrou a falha de ícones:** entre 22:38:46 e
  22:38:49 ocorreram quatro entradas laterais com `QS_SHADE_HANDOFF`, idades
  91–637 ms e `LIGHT_SCENE`. `QS_TILE_COLOR` registrou preto `ff000000` em
  modelos `ACTIVE`. Os painters ativos aparecem `eligible=true`, mas sem
  `QS_TILE_ICON_INK` na rota `BaseCanvas`; os `IDLE` apresentam eventos de
  tinta. Nas capturas brancas, Bluetooth e Quick Share exibem disco preto sem
  glifo visível. A intermitência dos ícones não se reduz a cena `UNKNOWN`.
- [x] **Nova rota restrita em código, pendente teste:** para um `PainterNode`
  ligado a modelo `ACTIVE` no fundo claro, com filtro Compose nativo identificado
  como um tint monocromático neutro,
  um `ColorFilter` temporário aplica `qs.tilelightonink` durante `draw` e
  restaura o original ao sair. Sem filtro, modelo incerto ou fundo escuro,
  mantém nativo. `QS_TILE_COMPOSE_FILTER` e `QS_TILE_DRAW_RESULT` discriminam
  aplicação e passagem pelas primitivas Canvas. Falha de ABI desativa só
  essa rota, sem desativar demais hooks.
- [x] **Slider no fim:** em 100%, os dois sliders registram `stage0/1/2=true`;
  brilho informa `w=268 h=554.8 result=20.1,0,227.8,554.8`, geometria dentro
  do DrawScope inset. O usuário ainda vê preenchimento que ultrapassa/retifica
  na extremidade. Recorte arredondado adicional dentro do próprio frame
  vertical foi implementado, sem alterar tamanho ou percurso do gesto.
- [ ] **Próxima validação:** confirmar filtro Compose em Bluetooth/Quick Share,
  cores pretas/brancas em abertura direta e lateral (espera longa incluída),
  sem alterar a estética colorida, e confirmar extremo 100% de brilho/volume.
  As capturas no próximo protocolo serão manuais, sem espera cronometrada:
  Enter encerra cada etapa; o script reúne logs e capturas feitas pelo usuário.

## Após PR #98: variação QS claro ao entrar pela shade (29/10, 21:32–21:34)

- [x] **Causa de abertura inconsistente identificada nos logs:** a abertura direta
  dispõe do prefetch do gesto superior, enquanto a passagem horizontal
  Notificações → QS chega com `expansion=1.0`, `prefetched=false`,
  `QS_BACKDROP state=UNKNOWN` e `QS_TILE_ICON_ROUTE reason=tone-unknown`.
  O painel fica temporariamente sob a paleta nativa. A shade havia medido
  `sceneLuma=0.87` menos de um segundo antes; sua captura não era aproveitada.
- [x] **Handoff provisório implementado em código:** uma amostra recente da shade,
  classificada pelos limiares do próprio QS, preenche a cena e a banda separada do cabeçalho na
  entrada lateral enquanto o QS faz sua própria captura. Exige expansão ≥95%,
  idade ≤2,5 s e ausência de troca de app após a medição. A abertura direta e
  o caminho com captura já pendente continuam inalterados.
- [x] **Amostras recentes em shade estacionária:** a shade repassa ao QS também as
  capturas de rotina sem mudança de tom; a banda superior continua independente
  e a frequência de amostragem do QS não foi alterada.
- [ ] **Validação no DZIF:** repetir 10 aberturas diretas e 10 passagens
  horizontais na mesma tela branca, comparando Wi-Fi, ícones do cabeçalho e
  `QS_SHADE_HANDOFF`/`QS_BACKDROP`/`QS_TILE_ICON_INK`. Confirmar a ausência da
  paleta nativa visível e de oscilação após a reamostragem. Repetir numa tela
  colorida/escura e numa tela recém-trocada. Código e testes unitários não
  constituem confirmação visual.

## Após o APK PR #96: coleta interativa 29/10, 15:27–15:37

- [x] **Cor QS reaproveitada entre aberturas, correção proposta:** `QS_TONE_ENTRY`
  registrou `fresh=true` com cor decidida na sessão anterior quando o painel foi
  reaberto rapidamente. `QsBackdrop.retire()` cancelava a captura mas mantinha
  `sampledAt` válido por 600 ms; agora invalida essa amostra. Uma nova abertura
  limpa a paleta anterior antes do prefetch do gesto. **Pendente:** validar no
  aparelho se a abertura rápida deixa de exibir discos pretos temporários.
- [x] **Controle `shadedarkglass` sem efeito, causa e código:** na coleta de opacidade
  o valor variou de 0.95 a 0.14 e foi recebido pelo SystemUI, mas
  `SHADE_MATERIAL_DECISION style=native veil=0` não usava essa configuração.
  Um ganho de alpha acima do padrão 0.14 agora chega ao blur individual por
  `setToneVeil` e, na rota SHARED, é composto sobre o corpo nativo. Padrão e
  preferência estética existente são preservados. **Limite:** valores de 0 a
  0.14 ainda equivalem à aparência padrão na rota nativa sem tinta Samsung
  (`semalpha=0`); resta avaliar necessidade de clareamento abaixo do padrão.
- [x] **Central bloqueada, rota de estado:** durante a abertura da shade, o log
  alterna entre `BAR_KEYGUARD=1` e `BAR_SHADE_LOCKED=2`. No estado 2 com painel
  expandido, agora o cartão usa as ópticas e a elegibilidade da shade, mesmo se
  a row conservar `mOnKeyguard=true`. `BAR_KEYGUARD` na abertura parcial conserva
  a lente de bloqueio. `SHADE_LOCKED_ROUTE` registra a decisão por row.
  **Pendente:** reproduzir o cartão isolado do print e testar o mesmo aplicativo
  com uma notificação nova, conferindo camada e rebind.
- [x] **Diagnóstico de ícones reforçado:** `QS_TILE_ICON_INK` passa a registrar
  a paleta efetivamente capturada pelo Painter, e um teste cobre a preferência
  `tilelighton=000000`, `tilelightonink=ffffff`. A coleta indica discos pretos
  configurados intencionalmente, mas não prova por que certos ícones continuam
  com tinta preta nem cobre todos os modelos pequenos.
- [ ] **Slider no final:** no log de geometria o progresso permanece centralizado
  no trilho interno; o vídeo mostra um defeito no trecho extremo que pode vir
  de uma camada nativa distinta ou da animação. Geometria mantida para não
  regredir o trecho já aprovado. Fazer captura com `QS_SLIDER_ORIGIN`,
  `QS_SLIDER_GEOMETRY` e vídeo 0–5% de brilho e volume na próxima revisão.
- [ ] **Validação pendente:** CI Android Debug/Release e suíte completa, revisão
  de PR, percurso KEYGUARD→SHADE_LOCKED, Theme Park OFF/ON, `shadedarkglass`
  0.14/0.5/0.95, QS em fundo branco/escuro, sliders e todos os tiles pequenos.
  A coleta exclui regressão generalizada sem Theme Park, não prova solução
  definitiva de todas as mudanças visuais.

## PR #95: coleta PR92, opacidade escura e reprodução da troca de formato (29/10)

- [x] **Controle da opacidade escura na shade, código:** `shadedarkglass` (0–0.95,
  padrão 0.14) ficou independente de `shadelightglass` e visível entre os controles
  principais da Central. As duas tintas escuras originais mantêm os alphas nativos
  com o padrão; a escolha também aparece no preview e cobre a notificação ao vivo.
  Testes unitários adicionados; **pendente** compilar e validar no Galaxy.
- [x] **Rota de ícones sem disco, código conservador:** um `QuickTile` comprovadamente
  sem disco (`Kind.NONE`) permite tinta monocromática configurada de ícone apagado na
  cena clara. Modelos não vinculados, cenas incertas e logotipos coloridos continuam
  sem override. Não afirmar que os 13 controles pequenos já estejam cobertos.
- [x] **Instrumentação adicional, código:** `QS_TILE_ICON_ROUTE_SUMMARY` e
  `QS_PALETTE_EFFECTIVE` podem ser emitidos com `trace=0`, em amostragem limitada.
  A deduplicação da paleta acompanha tanto a revisão do provider quanto a revisão
  realmente aplicada pelo `refresh()`, corrigindo o review P2 do PR #92.
- [x] **Slider quase no zero, código defensivo:** clip do desenho especial na área
  interna do trilho sem alterar a curvatura, largura ou âncora aprovadas; captura
  `QS_SLIDER_GEOMETRY` até 4% sem depender de trace. **Pendente:** conferir se o
  transbordamento relatado pelo usuário vinha dessa pintura ou de outra camada
  durante a animação; nenhuma correção visual está confirmada no DZIF.
- [x] **Verificação estática:** gerador de configurações, testes de distribuição
  (4 testes) e `git diff --check`. O Gradle local conseguiu iniciar, mas não rodou
  os testes Android: o ambiente não tem SDK. **Pendente:** CI do PR #95.
- [ ] **Experimento físico controlado:** manter todas as cores iguais, gravar e
  coletar logs do mesmo Quick Share primeiro como cápsula individual e depois
  movido para a grade pequena (e vice-versa), com cenas branca e colorida.
  Comparar `QS_TILE_BIND`, `QS_TILE_ICON_ROUTE_SUMMARY`, `QS_TILE_ICON_INK`,
  `QS_PALETTE_EFFECTIVE` e mudança de estado/modelo. Não assumir que a classe do
  modelo muda junto com o composable visual.
- [ ] **Instabilidade restante:** Theme Park OFF/notificação ao vivo que perde vidro,
  ícones pequenos/slider sem mudança de cor, pop-up com atraso na volta do branco,
  luz duplicada das cápsulas e extrapolação de preenchimento precisam de validação
  no novo APK. `qs.lightglassopacity` e `qs.lightoptics` já existiam no #92.

## Ampliação do PR #92: revisão estética do APK pré-merge (29/10, 12:26–12:32)

- [x] **Sliders verticais, código:** abaixo de um diâmetro, a largura do progresso
  permanece fixa e centralizada. O desenho especial usa ombro superior progressivamente
  achatado e curva inferior ancorada à borda de baixo; não deixa um disco independente
  em 0 %. Preserva a geometria horizontal e o gesto nativo. **Pendente:** validação
  tátil em 0, 1, 5, 10, 50 e 100 % nos sliders de brilho e volume no DZIF.
- [x] **Cápsulas QS claras com opacidade separada, código:**
  `qs.lightglassopacity` (0–1) e `qs.lightglasscolor` (RGBA) compõem um filme claro
  sobre o tom já usado em `qs.lightfill/qs.lightcolor`, sem criar uma segunda cápsula.
  Opacidade padrão `0` mantém a estética aprovada; o filme pode clarear a superfície.
  Cor e opacidade continuam independentes dos discos e dos fundos coloridos.
- [x] **Luz da lente em fundo claro, código:** `qs.lightoptics` (0–2, padrão 1)
  atenua o ganho de iluminação AGSL e a região de perfil 3 no compositor apenas
  quando a cena é clara. Não modifica o ganho global `sf.qslight`, a linha basal
  `qs.lightrim` nem as cenas escuras; a atenuação da região também reduz sua refração.
- [x] **Cadência e cancelamento do pop-up, código:** amostragem estacionária de
  1000→250 ms, confirmação de 200→100 ms e intervalo entre mudanças de 800→220 ms.
  Uma animação cancelada não finaliza mais a tinta obsoleta em `onAnimationEnd`.
  **Pendente:** validar latência nos dois sentidos, rampa real de 180 ms e custo de
  amostragem na SystemUI, em vez de concluir que a transição está perfeita.
- [ ] **Paleta configurada pelo usuário:** perfil `OneUILiquidGlass-ajustes (6).json`
  contém `desired.qs.tilelighton=000000` e `desired.qs.tilelightonink=ffffff`.
  O disco preto é coerente com essa preferência salva quando a cor é aplicada;
  continuam pendentes a intermitência da aplicação e os ícones que não recebem
  a tinta correta. Não alterar as preferências do usuário silenciosamente.
- [ ] **Visual:** comparar cápsulas QS claras com shade clara, sem mudar os valores
  aprovados de notificações. Testar ganho óptico em 1/0.5/0, opacidade em 0/0.2/0.5,
  contrastes dos ícones e comportamento do Theme Park ON/OFF. Confirmar compilação
  Android e review comments antes de merge.

## Diagnóstico complementar pós-PR #91 (29/10, PR seguinte)

- [x] **Rastreio de camadas da shade implementado em código:** `SHADE_LAYER_UPDATE`
  registra o papel (normal/dimmed/other) e drawable de cada fundo após atualização;
  `SHADE_LAYER_DRAW` registra qual `NotificationBackgroundView` realmente entrou no
  `onDraw`, a ordem, alpha, visibilidade, estado do vidro e se o frame foi renderizado
  pelo vidro ou pela Samsung. Amostra inicial e mudanças são capturadas com limite
  temporal; somente `trace=1`. Dois testes unitários do classificador e limitador passam.
- [x] **Origem da paleta dos discos instrumentada:** `QS_PALETTE_EFFECTIVE` informa
  revisão do provider, revisão do estilo, override bruto de `qs.tilelighton`, fonte
  (default/provider) e RGBA efetivo das tintas de discos, ícones e sliders. Isso permite
  confrontar `QS_TILE_COLOR applied=ff000000` com a configuração realmente recebida.
- [ ] **Shade Theme Park OFF e notificação ao vivo:** no APK pós-PR #90, o usuário
  reproduziu cartões que piscam, perdem o vidro ou ficam roxos quando chegam/atualizam
  notificações, tanto na shade padrão como com notificação ao vivo. O padrão visual
  sugere um mecanismo comum, **ainda não comprovado**. Capturar com `trace=1` e correlacionar
  `SHADE_LAYER_UPDATE`/`SHADE_LAYER_DRAW` com `LIFECYCLE`, `GLASS_APPLIED`,
  `SHADE_MATERIAL_DECISION` e `BACKGROUND_UPDATE`, comparando com Theme Park ON.
- [ ] **Discos QS ativos pretos intermitentes:** foram vistos Wi-Fi/Bluetooth pretos
  após abrir o QS, recuperando a tinta durante o fechamento parcial. O diagnóstico
  anterior tinha `QS_TILE_COLOR ... applied=ff000000` para cena clara, sem origem
  do override efetivo. Comparar agora `QS_PALETTE_EFFECTIVE` com `QS_TILE_COLOR`,
  `QS_TONE_ENTRY` e `TONE_COMMIT` em abertura direta e shade→QS. Não trocar paleta
  aprovada nem forçar recoloração de modelos não vinculados antes dessa correlação.
- [ ] **Validação real:** compilar APK, confirmar a cobertura dos novos eventos na
  SystemUI do S25 Ultra DZIF; repetir Theme Park OFF/ON e notificação ao vivo,
  depois reportar se a causa é camada nativa sobreposta, perda do GlassDrawable,
  configuração de paleta ou outro caminho de desenho.

O protocolo de reprodução e os comandos para coletar o diagnóstico serão entregues
diretamente na conversa; este arquivo acompanha somente o estado das pendências.

## Depois do PR #89: instrumentação e ajustes preparados em 29/10

Estado de cada linha: **código/teste local** não equivale à validação visual no S25 Ultra DZIF. O PR permanece em revisão até a coleta física.

- [x] **Painel nativo, controle independente em código:** `panelblurcap` limita os 250 px observados sem Theme Park a 52 px por padrão (ou `-1` para seguir a Samsung); `panelnativegray=0` remove `mBGColorAdjustment`; `panelcolor` adiciona tinta RGBA sem mexer nas notificações; `PANEL_BLUR_POLICY` mede valores nativos/aplicados. Teste puro do limite passou. **Pendente:** verificar via Theme Park ON/OFF, abrindo/fechando painel e edição ao vivo. Evitar afirmar remoção visual definitiva se a Samsung desenhar uma camada cinza fora de `SemBlurInfo`.
- [x] **Color picker em código:** HSV com quadrado saturação/luminosidade, matiz, barra de alpha e campo `RRGGBB/RRGGBBAA`; cada `Controls.Format.COLOR` usa o mesmo seletor. Alpha propagado a discos, ícones, cor do vidro claro, cor do painel e cores separadas do preenchimento dos sliders `qs.sliderlightcolor/qs.sliderdarkcolor`. Testes puros de parser e paleta passaram. **Pendente:** compilação/uso táctil real e validar salvamento, preview e transparência.
- [x] **Sliders em código:** corpo abaixo de um diâmetro encolhe nos dois eixos, sem oval achatada; sem disco residual em 0. `QS_SLIDER_GEOMETRY` registra tamanho final/offset nativo em 0–12% e 95–100%, `QS_SLIDER_COLOR` confirma tinta RGBA, e `QS_SLIDER_ICON_ROUTE` sonda os nós Painter de brilho/volume sem alterar ícones desconhecidos. Testes Java geométricos passaram. **Pendente:** verificar 0, 1, 5, 50, 99 e 100%, duas orientações e ícones visíveis.
- [x] **Reflexo secundário em código:** `qs.glint=0` desliga apenas o brilho AGSL extra no canto superior esquerdo; `QS_EDGE_LAYER_STACK` registra luz AGSL, contorno Compose e participação do compositor para distinguir sobreposição real. **Pendente:** confirmar que a linha duplicada desaparece e preservar a borda principal.
- [x] **Transições em código:** rampa QS de 180 ms em cena/cabeçalho quando a troca entre dois tons é confirmada; duração do `InkAnimator` View igualada; `QS_INK_TRANSITION`, `INK_ANIMATOR`, `POPUP_TRANSITION` e `TEXT_REAPPLY` diferenciam pedido de animação, início, cancelamento, conclusão e rebind. **Pendente:** ver pop-up/QS no aparelho e verificar supressão em gestos cancelados.
- [x] **Rota de ícones pequenos instrumentada:** `QS_TILE_ICON_ROUTE` registra para cada Painter modelo, estado, cena, revisão e motivo de não elegibilidade; `QS_TILE_ICON_INK` passa a registrar também a mudança de ACTIVE para IDLE e o desenho Canvas, sem texto ou SSIDs. **Pendente:** associar ícones pequenos não vinculados ao modelo real sem heurística; confirmar se algum usa shader/Canvas alternativo.
- [x] **Notificações customizadas instrumentadas:** `CUSTOM_TEXT_ROUTE` relata elegibilidade, cor atual e fundo próprio para textos RemoteViews desconhecidos, preservando conteúdo textual e sem alterar a decisão de cor. **Pendente:** texto da Drogasil com fundo branco, coleta real.
- [ ] **Cobertura não comprovada pelo telefone:** emissor de cinza fora de `SemBlurInfo`, APIs de ícones que não passam por Painter/Canvas, cabeçalho do relógio não vinculado, toast refeito pela Samsung, atualização ao vivo da lockscreen e notificação customizada desenhada em Canvas próprio. A instrumentação marca os caminhos conhecidos e seus pontos de saída; ausência de evento de um caminho alternativo ainda exige captura estrutural do DZIF antes de criar um hook.
- [ ] **Revisão física/CI:** PR novo e build Android, Theme Park ON/OFF, shade→QS e abertura direta, fundo branco/colorido/preto, sliders extremos, abertura/fechamento de HUN e custom notification, review comments pendentes. A correção do fantasma na shade foi relatada como resolvida; monitorar regressão sem refazê-la.
- [ ] **UI futura:** página própria Central de controle com previews reais, favoritos acessíveis na inicial, inglês padrão + português alternável, controles de ícones do cabeçalho e dos sliders quando seus donos forem comprovados; nomes de superfície claros, sem o rótulo “Controles rápidos”.

## Após merge #88: coleta com Theme Park ON/OFF e build falho (29/10, 09:48–09:49)

- [x] **Falha de compilação #88, corrigida em código:** `QuickSettingsHooks` (pacote
  `hooks`) acessava `QuickSettingsGlass.CLEAR` (pacote `glass`), que tinha
  visibilidade de pacote. Constante tornada `public`; teste do pacote consumidor
  impede voltar a compilar apenas os testes locais e falhar no Android. O erro
  concreto foi enviado pelo usuário; validar compilação Android no CI do novo PR.
- [x] **Regressão da shade sem Theme Park, causa encontrada e correção proposta:**
  `GLASS_APPLIED` ocorre tanto com Theme Park desligado quanto ligado, com
  `Backdrop=SHARED`. Contudo, o drawable `SeslRecoilDrawable` nativo tem alpha
  estável **77/255** sem Theme Park e **255/255** ligado. `GlassDrawable.configure`
  copiava esse alpha para o próprio vidro, deixando-o 70% mais fraco no primeiro
  caso; a shade compartilhada agora usa alpha 255 em repouso e o alpha do
  conteúdo apenas durante saída comprovada. Teste unitário cobre 77, 56, 255 e
  0 de alpha nativo; validação visual ainda pendente.
- [x] **Overlay realmente muda:** `cmd overlay list` contém
  `android:ThemePark_NotificationPanel` e `android:ThemePark_dummy` só após religar
  Theme Park. Não há evidência de mudança da classe da notificação; os mesmos
  IDs recebiam `GLASS_APPLIED` em ambos os cenários.
- [x] **Fantasma no gesto cancelado não reproduzido pelo usuário no APK #87:**
  na etapa de 09:49:41–09:49:54, `QS_EDGE_EXIT` registra
  `regionsBefore=8 regionsAfter=0 alphaPositiveAfter=0`. Não atribuir essa
  resolução à PR #87 sem um teste A/B; manter observação como regressão.
- [ ] **Aparelho:** verificar shade com Theme Park OFF/ON em fundo claro e
  colorido após o novo APK; comparar `SHADE_SHARED_ALPHA native=77 glass=255`
  versus `native=255 glass=255`. Confirmar remoção/fade dos cartões para evitar
  que o vidro sobreviva ao conteúdo.
- [ ] **Discos pequenos e sliders:** coleta ainda mostra `tileModel=unbound`,
  `state=unverified` e várias ópticas `fallback` para nós Compose. Não aplicar
  paleta a círculos sem identificação de classe/estado, nem afirmar correção dos
  ícones de brilho/volume apenas porque a barra foi desenhada.


## PR #88: Theme Park desligado e paleta de controles, relatos 29/10 09:23–09:26

- [x] **Correção do review P2 do #88, testes locais:** a rampa de `SharedBackdrop`
  passa a usar `shadeDarkFill`/`shadeLightFill`, que são as tintas efetivamente
  desenhadas pelo corpo nativo, nos endpoints; `nativeTint` continua para o blur
  quando ele existe. Teste cobre a continuidade de ida e volta. Validar no DZIF.
- [x] **Discos desligados sem fundo (contrato e código):** `qs.hideoffdiscs=1`
  remove somente fundo e contorno do círculo `IDLE` com `QuickTile` identificado,
  em cenas claras e escuras. Um `NONE` verdadeiro, as cápsulas médias e os estados
  `UNKNOWN` permanecem nativos. Desligar esse toggle libera a cor/opacidade de
  discos desligados. Testes unitários cobrindo estados e preservação de conteúdos.
  **Ainda não comprova** os discos pequenos que não vinculam modelo.
- [x] **Acesso aos controles existentes na UI (código):** grupos de discos,
  ícones e opacidade por cena aparecem no bloco da Central de controle; termo
  `Controles rápidos` removido dos pontos principais. Sem preview QS dedicado.
- [ ] **Tema Samsung sem Theme Park (regressão alta):** prints mostram cartões
  cinza/azul opacos, tanto em fundo branco quanto colorido, enquanto lentes QS
  seguem ativas. Comparar com Theme Park ligado os caminhos `GLASS_APPLIED`,
  `NATIVE_FALLBACK`, `SHADE_MATERIAL_DECISION`, `DRAW_HOOK_CALLED`, `LIFECYCLE`
  e as sobreposições (`cmd overlay list`). Não presumir que a classe mudou.
- [ ] **Classificação de discos com Theme Park desligado:** hoje a distinção
  ACTIVE/IDLE ainda usa alpha do preenchimento. Um disco cinza opaco que
  representa controle desligado pode ser classificado ACTIVE. O novo toggle
  só remove IDLE; precisamos do estado real do modelo para estender a mudança
  aos pequenos sem alterar por engano os ligados.
- [ ] **Sliders sem Theme Park:** os ícones de brilho e volume ficam quase
  invisíveis sobre preenchimento branco. Precisam de tinta estável por estado/cena,
  independente da composição da barra, sem modificar geometria ou porcentagem.
- [ ] **Controle de cor RGBA real:** seletor HSV (barra de matiz + quadrado
  saturação/luminosidade + barra alpha) no editor, inclusive opacidade dos
  discos ligados e preenchimento dos sliders; cor e alpha por cena e estado.
  Atualmente somente discos desligados possuem alpha independente, via slider.
- [ ] **Página exclusiva Central de controle:** preview realista dos discos,
  cápsulas pequenas/médias, sliders e painel nos fundos claro/colorido/preto,
  pois a prévia atual de Central mostra notificações. Organizar parâmetros e
  dependências sem expor nomes internos na tela principal.
- [ ] **Inglês como idioma padrão + português selecionável:** extrair todas
  as strings para recursos e implementar configuração de idioma, preservando
  o português como opção completa. Não traduzir apenas nomes de menus.
- [ ] **Reflexão dupla no canto superior esquerdo de todas as cápsulas QS:**
  observada também em capturas antigas; investigar sobreposição da borda Compose,
  `lightoutline`, luz AGSL e/ou amostragem do compositor. Não reduzir globalmente
  a luz sem identificar a camada redundante, para preservar colorido/preto.


## Revisões dos PRs #85, #86 e #87 (29/10)

- [x] **Review P2 do #85** (`SharedGlassFill`): durante a interpolação, a tinta
  compartilhada segue todos os frames, independentemente da troca de `lightStyle` no
  ponto médio; fora da rampa mantém a distinção entre material nativo e claro.
  Regressão coberta por teste unitário; requer verificação visual no DZIF.
- [x] **Review P2 do #86** (`QsTileProbe`): a deduplicação inclui identidade da instância
  e estado, de modo que tiles distintos com os mesmos booleanos não percam snapshots.
  Teste unitário confirma privacidade e chaves diferentes.
- [ ] **Review do #87**: ainda em execução quando consultado; não havia comentários
  técnicos publicados. Reavaliar se aparecerem novos apontamentos.

## Evidência do APK #87, coleta 29/10 08:51–08:53

- [x] **Falso arraste do brilho durante volume, causa comprovada:** os dois sliders usam
  o mesmo `DrawScope` (`id=d2f618a`). Às 08:52:14, o volume mudou de ~49% a 100%,
  enquanto o brilho permaneceu em ~61,97%; porém o mapa de comprimentos indexado
  somente por scope comparou o último valor do volume com o do brilho e disparou
  `QS_EDGE_SUPPRESS ... released=8` no teste de volume. Histórico separado por
  **scope + role** e coberto por testes; confirmar no próximo APK. Ainda pode haver
  mudança real automática de brilho enquanto outro controle recebe toque.
- [ ] **Discos pequenos:** somente três identidades distintas aparecem em
  `QS_TILE_COLOR`, todas `ACTIVE`, enquanto `QS_TILE_BIND` identificou quatro modelos
  de `QuickTile` no trecho coletado; o quarto pode não ter disco. A instrumentação
  existente é limitada por amostragem, não prova a identidade de cada um dos 15
  pequenos. Coletar `QS_TILE_COLOR_DECISION` do #88 para identificar os não vinculados.
- [ ] **Shade → QS:** esta sessão contém etapas colorido, branco, brilho, volume e
  ajuste ao vivo, mas não marca separadamente a transição horizontal shade → QS.
  Testá-la com `QS_TONE_ENTRY`, `TONE_CAPTURE_DONE source=...` e
  `QS_TILE_COLOR_DECISION` no #88.
- [ ] **Luz no fundo branco:** vídeo do #87 confirma contornos e interiores claros de
  contraste desigual; `lightoutline` entra no shader apenas em LIGHT_SCENE. Separar
  visualmente ganho do shader e opacidade do interior antes de alterar a óptica aprovada.

## Próxima mudança após a coleta QS #86 (29/10, 07:37–07:39)

- [x] Ligado/desligado do slider distinguido pelos callbacks tipados `BrightBarKt` e
  `VolumeBarKt` em `BidirectionalBar` (argumento 12); identidade propagada para a lambda
  diferida de desenho, em vez de associada ao `DrawScope` compartilhado. Falta confirmar em
  aparelho `QS_SLIDER_STATUS role=brightness/volume` e volume sem `QS_EDGE_SUPPRESS`.
- [x] Discos dos QuickTiles: no DZIF, o estado desligado sem alpha usa a sentinela
  `bg=outline=00234b60` e o item *sem disco* usa `bg=outline=0`. Paleta independente no
  fundo claro para ligados/desligados, com separação de tinta dos ícones; modo escuro/colorido
  opt-in desligado para preservar a estética aprovada. Só vinculamos o disco e o ícone ao
  mesmo modelo identificado por `QsTileProbe`; os ícones não vinculados não mudam.
  **Ainda não validado no aparelho**: `QS_TILE_COLOR` e `QS_TILE_ICON_INK` devem mostrar
  aplicação e contraste real em cada estado.
- [x] `trace` agora aparece na página inicial como toggle de diagnóstico; o estado solicitado
  vem do app e a legenda diferencia espera de confirmação do SystemUI. A propriedade bruta
  `getprop debug.oulg.trace` pode continuar `0` enquanto o snapshot efetivo é `1`.
- [x] Catálogo e matriz de controles regenerados: 135 chaves no total. Preservados os valores
  de `qs.fill`, `qs.lightfill` e todos os parâmetros ópticos existentes.

### Pendências seguintes (não corrigidas por essa mudança)

- [ ] **PR #87 no aparelho, paleta parcial**: relato de 29/10 indica adaptação em alguns
  tiles grandes (Wi-Fi e controles inferiores), mas nenhum dos pequenos. Correlacionar
  `QS_TILE_SURFACE_COMPOSE tileModel=unbound`, `QS_TILE_MODEL`, `QS_TILE_COLOR` e
  `QS_TILE_ICON_NODE` para distinguir círculo sem disco, modelo perdido em lambda Compose
  e classificação incorreta; não recolorir círculos não verificados por heurística.
- [ ] **Entrada shade → QS não adapta as cores**: abertura direta adapta ao menos alguns
  controles, mas a transição horizontal a partir da central de notificações não. Comparar
  `TONE_CAPTURE_REQUEST/DONE`, `TONE_COMMIT`, `QS_RESAMPLE` e `QS_TILE_SURFACE_COMPOSE`
  nos dois caminhos para separar captura da cena, atualização e vínculo do tile.
- [ ] **Sliders sem adaptação de cor à cena**: verificar papel de brilho/volume, cor efetiva
  da primitiva e desenho no `LIGHT_SCENE`, sem alterar geometria/zero aprovado.
- [ ] **Fantasma de contornos no gesto horizontal abortado**: no build anterior ao PR #87,
  ao arrastar parcialmente a shade em direção ao QS e soltar para voltar à shade, aparecem
  contornos ópticos de cápsulas QS que não ficaram visíveis. Captura em vídeo de 29/10;
  distinguir resíduo durante a animação de região persistente após o cancelamento. Verificar
  `expansionFraction`, liberação efetiva de regiões em `QS_EDGE_EXIT`, sessão e alpha do
  compositor em cada sentido do gesto, inclusive sem cruzar o limiar de abertura completa.
- [ ] **Excesso aparente de luz nas bordas apenas sobre fundo branco**: comparar a mesma
  cápsula em cena clara e colorida. A captura clara mostra interior cinzento e contorno
  mais evidente; hipótese prioritária é contraste entre tinta escura da cápsula e aro
  branco, não aumento comprovado da energia do AGSL. Avaliar primeiro interior claro com
  tinta legível dos discos/ícones/labels (dependente da validação do PR #87), preservando
  cenas coloridas/escuras. Se persistir, medir separadamente aro Compose, óptica AGSL
  e região do compositor e avaliar ganho por cena. Não mexer no `sf.qslight` global às cegas.
- [ ] Relógio real da shade (`QS_CLOCK_CANDIDATE` sem nó): localizar hook antes de mudar tinta.
- [ ] Ícones do lápis e engrenagem: toggle independente dos ícones dos tiles.
- [ ] Transição gradual do pop-up e confirmação da rampa de 180 ms.
- [ ] Baixíssimo preenchimento dos sliders e possível base retificada na curva.
- [ ] Contraste branco das notificações com controle exclusivo ao fundo claro, sem afetar o colorido.
- [ ] Live updates não-mídia no estado parado e na lockscreen; depois mídia.
- [ ] Toast Samsung que substitui o vidro após a criação.
- [ ] Confirmar tinta dos labels e feedback visual dos controles em todas as cenas.
- [ ] Validar que o refresh funciona com alterações no app, sem reiniciar SystemUI.

## Evidência DZIF do PR #84 (28/10, 23:26–23:30)

- Diagnóstico complementar do usuário: desligar `debug.oulg.shadeblur` tornava inoperante
  `shadelightglass`. Confirmado no código: `SharedBackdrop` descartava `measuredVeil` porque
  `pushToneVeil` somente notificava `compBridge` ou `semBridge`, ausentes no blur compartilhado.
  A correção pinta a cor clara diretamente na cápsula, sem blur por cartão, substituindo o
  preenchimento fixo para não somar dois véus brancos. Novo log: `SHADE_SHARED_DRAW`.

- O arquivo `OULG_PR84_DIAG_20261028_232634.tar.gz` registrou todas as nove etapas. A propriedade
  bruta `debug.oulg.shadelightglass=0.34` ficou estável, mas o **Tuning efetivo** passou por
  `shadelightglass=0.4` (23:28:45), `0.35` (23:29:15) e `0.4` (23:29:34), confirmando
  entrega via `ConfigClient` e prioridade do valor salvo no app. A propriedade bruta não é
  o valor efetivo; a UI anterior dava a entender que era.
- O PR #85, mesclado, passou a invalidar as notificações após a publicação do `Tuning` e a
  desenhar o véu claro em `SharedBackdrop` com `shadeblur=0`. O usuário confirmou visualmente a
  resolução, sem necessidade de ativar blur por cartão.
- O QS desenhou labels com `finalTone=ff1d1d1d` e manteve óptica (`QS_OPTICS_DRAWN`). A origem
  de ambos os sliders permaneceu `role=unknown` (pilha R8), e **o arraste do volume também
  disparou `QS_EDGE_SUPPRESS`**. O volume continua pendente: não inferir sua identidade pelo
  `DrawScope`, que é compartilhado. A próxima sondagem registra também a assinatura real e os
  argumentos tipados de `BidirectionalBar` (`QS_SLIDER_BAR_ABI` / `QS_SLIDER_BAR_ARGS`) para
  distinguir as barras sem depender da pilha R8.
- Além dos `CONTAINER`, o log de 23:29:40 já contém círculos `ACTIVE` com `bg=ffffffff`
  e `NONE` com `bg=0` ou `234b60`. A ausência de `IDLE` não prova sua inexistência; faltava
  associar os círculos aos modelos e estados reais dos tiles. A próxima sondagem registra
  o `tileModel` ativo, o owner da composição, os campos tipados dos modelos e os nós de pintura
  dos ícones. Todos os valores de texto/SSID continuam excluídos. Não mudar cor por heurística.
- `QS_CLOCK_CANDIDATE role=unbound` ainda aparece: a hora visível não está vinculada ao nó de
  cabeçalho. A próxima coleta inclui a origem de pilha sem texto para localizar o desenho.
  A transição do pop-up foi requisitada com `rampMs=180`, sem confirmação visual.

Revisão 28/10/2026 (horário de Fortaleza). Este documento é o checklist acumulado do relato do usuário;
não confundir implementação de diagnóstico com correção visual validada no Galaxy S25 Ultra
DZIF (Android 17). Base aprovada: efeito óptico atual das cápsulas QS sobre fundo colorido/preto,
player, notificações transparentes sobre colorido/preto e ausência de fantasmas no arraste do
brilho. Preservar `qs.fill=0.85` e `qs.lightfill=0.05`; não escurecer cartões da shade branca.

## Implementado neste branch, ainda pendente de validação no DZIF

- [x] Sondagem **somente leitura** de funções de composição QuickTile/IconTextTile: assinaturas,
  tipos dos argumentos, booleanos e cores, sem nomes de apps/SSID nem texto.
- [x] Sondagem de cores e formas de entrada do `BoxWithOutline`, inclusive candidatos a discos,
  sem alterá-las.
- [x] Classificação conservadora por origem do slider (`brightness`, `volume`, `unknown`), com
  logs limitados; quando comprovadamente volume, não suprime outras lentes. Origem desconhecida
  mantém a lógica existente para não regredir o brilho. A distinção depende do stack real.
- [x] Invalidar desenho/recomposição ao receber **qualquer revisão** nova de configuração,
  mesmo sem alteração nos números de `QsStyle`.
- [x] Redesenho de QS após a **publicação assíncrona efetiva de `Tuning`** na thread de
  configuração; evita redesenhar apenas com valores antigos e esperar trocar de cena depois.
- [x] Trilha `CONFIG_RECEIVED` → `CONFIG_DISPATCH` → `QS_CONFIG_RECEIVED` →
  `TUNING_DISPATCH` → `QS_TUNING_APPLY` → `QS_COMPOSE_REFRESH` → `QS_CONFIG_RENDER`
  para medir recepção versus pintura efetiva do texto.
- [x] Protocolo interativo com leitura do `/dev/tty`, Enter para avançar, `p` para pular,
  Ctrl+C para empacotar, `trace` temporário restaurado e um único `.tar.gz` em Downloads.

## Prioridade alta, requer capturas reais do APK desta branch

- [ ] **15 discos e ícones de Quick Settings**: correlacionar `QS_TILE_BIND` com controles
  ligados/desligados no fundo claro e escuro. Implementar adaptação de *fundo do disco* e
  *cor do ícone* para cada estado e cena, respeitando a cor de destaque desejada. Não alterar
  ícones por tentativa nem herdar automaticamente as cores do Theme Park.
- [ ] **Volume não deve esconder lentes alheias**: confirmar se a origem é identificada em
  ambos os sliders; se `unknown`, descobrir o owner Compose real e associar interação à barra,
  sem suprimir a do brilho.
- [ ] **Labels e cabeçalho**: confirmar cor final em `QS_CONFIG_RENDER` e visual; manter alto
  contraste no fundo branco, texto claro em fundo escuro, sem cinza de baixo contraste.
- [ ] **Relógio da central de notificações**: identificar a instância efetivamente desenhada
  e seu caminho de cor; não confundir com o relógio da central de controle ou View legado.
  Decidir entre tinta adaptativa e relógio/cabeçalho fixos brancos com toggle independente.
- [ ] **Lápis, energia e engrenagem do QS**: identificar os ícones próprios do cabeçalho e
  dar toggle separado da adaptação dos ícones dos 15 tiles; opção para ficarem brancos sempre.
- [ ] **Propagação ao vivo dos ajustes**: medir tempo desde geração/observador do provider
  até render do nó e pixel visível; investigar `Tuning` assíncrono, draw cache e refresh que
  atualiza só depois de trocar a cena ou reiniciar SystemUI. Corrigir rótulos de “imediato”
  enquanto o comportamento não for imediato.
- [ ] **Notificações sobre fundo branco**: aumentar levemente a luminosidade/branco dos cartões
  (comparar print de ~20h com atual) sem aumentar efeito “radioativo”, sem escurecer e sem alterar
  a shade sobre fundo colorido/preto. Isolar controle por cena.
- [ ] **Pop-up heads-up**: restaurar transição gradual e curta de tinta/vidro que existia
  antes da regressão, sem clique abrupto e com baixo atraso quando fundo muda de branco para
  colorido e vice-versa. Capturar `POPUP_TRANSITION` e vídeo com eventos temporais.

## Prioridade média, implementação depois da identificação de classes

- [ ] **Slider de brilho e volume em baixíssimo percentual**: evitar a base retificada / ponta
  semipiramidal, preservar semicírculo suave e zero verdadeiramente vazio, testar 0/1/5/50/100%.
- [ ] **Controles granulares na interface**: separar modo claro vs escuro/colorido, ligado vs
  desligado, disco vs ícone vs label; distinguir blur do painel, blur da cápsula, shade/tinta,
  borda e luz sem expor jargão interno aos usuários. Tornar organização e nomes compreensíveis.
- [ ] **Tema e override Theme Park**: localizar origem nativa e prioridade do Theme Park;
  determinar quais propriedades devem ser reaplicadas em recomposição vs apenas no evento.
- [ ] **Live updates não-mídia**: manter vidro quando expandidas e imóveis na área superior
  esquerda; hoje só aparecem transparentes durante o gesto e depois volta a superfície nativa.
  Identificar criação, rebind, overlay/SurfaceControl e transições. Preservar mídia atual.
- [ ] **Toasts**: vidro aparece na criação e a Samsung repõe toast cinza; identificar View
  e compositor definitivos e manter o estilo durante todo o ciclo de vida.

## Depois da estabilização

- [ ] **Live updates de aplicativos não-mídia na lockscreen**: cápsula inferior com vidro
  permanente, sem comprometer toque, desbloqueio e segurança.
- [ ] Validar mídia na pilha de Live Updates e na cápsula compacta da lockscreen.
- [ ] Validar consumo de reamostragem/performance, ausência de crashes SystemUI, rebinds
  após troca de app/tema e custo dos hooks com `debug.oulg.trace=0`.

## Critérios de aceite

1. Testes unitários, lint e APK, mas **sem declarar sucesso visual com base neles**.
2. Diagnóstico DZIF: hook encontrado, argumento, estágio de composição e draw real.
3. Fotos comparáveis claro/colorido/preto e gravação curta para latência/lifecycle.
4. Confirmar ausência de alterações indevidas em player, vidro do QS escuro/colorido,
   shade escura/colorida e fantasma do brilho antes de merge.
# PR #104 — primeira pintura por pixels compartilhados (30/10/2026)

- [x] O vídeo `85798.mp4` mostra a abertura da QS com o material inicialmente branco e
  uma troca tardia para a tinta escura. O log de #103 registra `QS_BACKDROP UNKNOWN` na
  entrada e a classificação aproximadamente 150 ms depois. No estado UNKNOWN as lentes
  usavam ganho óptico 1.0; na cena clara, 0.36, produzindo um clarão de contorno.
- [x] `ShadeTone.observe` mantém **um único frame capturado no CaptureHub** (8 Hz, 1/8 da
  resolução, somente luminância, todo o display) e acessível tanto à QS quanto à shade.
  Cada painel escolhe a tinta a partir do mesmo frame real com até 250 ms; nenhum cache
  baseado no pacote/app anterior. Enquanto o painel está aberto, os resamples preferem
  essa fonte; a captura de abertura existente continua como fallback se a amostra não
  estiver disponível. Sem pixels recentes não há garantia de primeira tinta correta.
- [x] Enquanto o estado óptico é desconhecido, usa o ganho/contorno conservador de fundo
  claro em vez do branco com intensidade máxima. Preserva a potência aprovada em fundo
  escuro após a classificação, assim como a geometria dos sliders e arte do player ativo.
- [x] `QsTileProbe` vincula `ComposableLambdaImpl` do `IconTextTile` ao modelo real
  `QuickTile`, por identidade. `QsContentHooks` transfere a origem para os nós Painter
  criados no corpo diferido. Só um modelo verificado, estado ACTIVE/IDLE/NONE e filtro
  monocromático podem receber nova tinta; lambdas compartilhadas por modelos diferentes
  são ignoradas. `QS_TILE_DEFERRED_READY`, `QS_TILE_DEFERRED_ROUTE` e
  `QS_TILE_ICON_ROUTE_SUMMARY owner=tiles.IconTextTile.deferred` permitem confirmar no DZIF.

**Validação pendente em aparelho:** a fonte passiva tem custo contínuo de captura e deve
ser aferida quanto a bateria, jank e `CAPTURE_STATS`. Testar troca de páginas branca/escura
no mesmo Chrome e vídeos claros/escuros no mesmo aplicativo, abertura direta e lateral
(notificações → QS). Se a origem diferida não aparecer em `QS_TILE_DEFERRED_ROUTE`, os
15 ícones continuam não comprovados, mesmo com testes JVM verdes. Captura protegida ou
falta do `CaptureHub` ainda pode exibir a tinta nativa no primeiro frame.

# QS113 — gate pós-troca de tarefa, crossfade e custo (31/10/2026)

Base: laudo de 31/10 (pacote `OULG_AB_20261031_172851`, vídeo em 1×). Nenhum
item abaixo foi validado no Galaxy; apenas testes JVM e build local.

- 🔧 **Espera de ~370–392 ms escuro→claro, causa no código:** `PanelScene`
  considera "forte" a luz só a partir de 0,80 (`FAST_LIGHT_LUMA`) ou 0,90
  (`MID` 0,70 + `STRONG` 0,20); 0,754/0,780 eram leituras fracas e esperavam
  `confirmMs=150` após o candidato **e** `dwellMs=600` após o último commit
  (`ToneGate`). A direção escura é forte já em ≤0,50, daí a assimetria.
  Correção: `BackdropEvents.fire` marca a tarefa em `PanelScene.task`; por
  600 ms, uma amostra **posterior** ao evento e espacialmente consistente
  (≥2/3 das 32 faixas do lado novo de `MID`) confirma o candidato na amostra
  seguinte (candidato e confirmação ambos posteriores ao evento), com dwell mínimo de 100 ms. Duas amostras continuam necessárias;
  sem evento de tarefa (vídeo, flash, scroll) a histerese é a original.
- 🔧 **Decisão compartilhada:** a shade usa a mesma `PanelScene`; após troca de
  tarefa ela também confirma mais cedo. ☐ Confirmar sem regressão em cartões,
  heads-up e blur.
- 🔧 **Commits escuros antes do fim da captura:** vêm do amostrador passivo de
  8 Hz (`ShadeTone.listen` → `acceptShared`), não da captura da QS; leitura
  ≤0,50 é forte e passa de imediato.
- 🔧 **Fade imperceptível:** a rampa de 120 ms nominais durava ~42 ms em 0,35×
  (4 callbacks), e o interpolador padrão AccelerateDecelerate somava-se ao
  smoothstep. Agora `InkTransition.compensated` (165 ms visíveis, compensação
  limitada a 4×, sem divisão por zero, escala >1× preservada, 0×/animações
  desligadas = imediato) e interpolador linear. Notificações inalteradas.
- 🔧 **Retarget:** o animador cancelado é desanexado antes do `cancel()`; antes
  o `onAnimationEnd` do cancelado aplicava o alvo antigo e recompunha tudo. A
  nova rampa parte do valor apresentado; fechar o painel fixa o valor final.
- 🔧 **UNKNOWN com painel aberto:** captura obsoleta não zera mais a paleta
  visível (antes voltava à tinta nativa e a troca seguinte era `immediate`);
  captura indisponível só a mantém se não houve troca de tarefa desde a
  amostra visível (app seguro volta à tinta nativa). Abertura sem amostra
  continua começando de UNKNOWN.
- 🔧 **Custo:** `QS_COMPOSE_REFRESH` só com `trace`; a atualização completa do
  início da rampa conta como primeiro quadro (sem segunda invalidação dos ~147
  escopos no mesmo quadro); `lerpPremultiplied` sem alocação; assinatura de
  log do disco só com `trace`; `getDurationScale` resolvido uma vez.
- 🔧 **Instrumentação (`trace`):** `QS_TONE_SAMPLE` registra luma, `takenAt` e
  motivo do gate (`candidate`, `hold-confirm`, `hold-dwell`, `strong`,
  `confirmed`, `task-confirmed`...); `QS_INK_TRANSITION` e `QS_BACKDROP`
  registram duração nominal, visível e retarget.
- ☐ **Medir no Galaxy:** primeira amostra clara → `task-confirmed` (<150 ms
  esperado com amostras de 8 Hz), vídeo 1× e 0,35×, A–B–A com `trace`/`perf`
  desligados (propriedades **e** app), Perfetto/FrameTimeline para quadros
  apresentados. Jank/P95/CPU continuam sem nova medição.
- ☐ Não feito nesta rodada: tornar `INK_VISIBLE_MS` configurável (exige
  catálogo/gerador/matriz); reduzir a recomposição dos ~147 escopos para só os
  nós de cor de composição (sem prova no DZIF de quais dependem dela); vidro
  restrito às bordas (registrado, sem reprodução — não mexer em óptica).
