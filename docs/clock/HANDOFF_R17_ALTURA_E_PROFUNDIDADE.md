# Handoff R17 — altura do relógio com Depth (item 2) e relógio atrás da paisagem (item 3)

Especificação de trabalho para uma nova instância. Escopo: somente o relógio da lock screen e o editor (Dressroom). Repositório `igorcv88/OneUILiquidGlass`. A estética do vidro segue em outra linha (PR #221, rodadas 16–16d); não alterar o material nesta frente salvo o necessário para compor a máscara.

## 0. Regras que continuam valendo

- Trabalhar em branch próprio e PR em **draft**. Nada de merge, release ou alteração da draft release `clock-apks` sem pedido explícito do proprietário. Não alterar a assinatura.
- Base: o branch `clock/r16-flat-frosted-glass` (PR #221) enquanto ele não for mesclado, porque toca os mesmos arquivos (`ClockHooks`, `GlyphGlass`, `DepthSource`, `StretchExclusion`). Se o #221 já estiver na `main`, partir da `main`.
- Logs só com metadados (geometria, hashes, contagens). Nunca pixels, texto de notificação ou fotos. Fotos do proprietário são privadas.
- Respostas ao proprietário: diretas, técnicas, sem entusiasmo, em português.
- Hipótese não é causa. Toda afirmação sobre contrato Samsung deve citar a fonte (log no aparelho, assinatura verificada, ou classe/método confirmado) e marcar o que é inferência.

## 1. Ferramentas e bloqueios conhecidos desta sessão

- **Maven Central responde 429** para o Robolectric no ambiente da nuvem. Solução que funcionou: init script local (fora do repo) que troca o repositório pelo espelho do Google e passa `robolectric.dependency.repo.url` depois da avaliação do projeto:

  ```groovy
  def mirror = 'https://maven-central.storage-download.googleapis.com/maven2/'
  beforeSettings { settings ->
      settings.dependencyResolutionManagement.repositories.configureEach { r ->
          if (r instanceof MavenArtifactRepository && r.url.toString().contains('repo.maven.apache.org')) r.url = mirror
      }
      settings.pluginManagement.repositories.configureEach { r ->
          if (r instanceof MavenArtifactRepository && r.url.toString().contains('repo.maven.apache.org')) r.url = mirror
      }
  }
  gradle.projectsEvaluated {
      gradle.rootProject.allprojects { p ->
          p.tasks.withType(Test).configureEach { t -> t.doFirst { t.systemProperty 'robolectric.dependency.repo.url', mirror } }
      }
  }
  ```
  Uso: `./gradlew --init-script <arquivo> --no-configuration-cache testDebugUnitTest`. Renders de host: `OULG_RENDER_DIR=<dir>`.
- **CI**: `android-and-contracts` e `Sign temporary PR APK`. Falha de download do Robolectric (SHA-512 mismatch / 429) é infraestrutura: uma reexecução no máximo.
- **Decompilação**: nesta sessão o classificador de permissões bloqueou rodar `jadx` sobre os APKs Samsung. A próxima instância deve pedir ao proprietário permissão explícita antes (ou ele adiciona regra de permissão) — a análise do caminho de medição do editor depende disso. Alternativa sem decompilar: rastreamento dinâmico por Xposed (seção 2.3, passo E1).
- **APKs**: a draft release `clock-apks` tem `OULG_Clock_APKs.zip` (153 MB, 29/11/2026) com SystemUI, `aodservice`, Dressroom, `wallpaper.live` (SpriteWallpaper) e `clockpackage`. Ler apenas (download via `gh api -H "Accept: application/octet-stream" repos/igorcv88/OneUILiquidGlass/releases/assets/<id>`). A entrada final `apk-sha256.txt` do zip está sobreposta: extrair APK por APK com `zipfile` e ignorar essa entrada. `wallpaper-res.apk` aparece na validação mas não está no zip.

## 2. Item 2 — altura do relógio com Depth

### 2.1 Relato do proprietário

Com Depth ligado, o relógio fica largo e curto; nem a expansão máxima do Samsung permite puxá-lo verticalmente para preencher o espaço. Antes, sem Depth, o próprio Samsung esticava os dígitos (Stretch adaptativo) e o relógio ocupava a área. Na referência Apple o relógio é alto e preenche a área disponível. Isso vale na lock screen e no editor.

### 2.2 O que está verificado

- Hook do solver em SystemUI: `StretchExclusion` engancha `aod.fa6.a(rt0, String sceneId, Region region, rt0, StretchMeasureData, Rect)`; as alturas resultantes estão em `rt0.g` (List). O manager `aod.ys3` guarda cenas já medidas em `T` (ConcurrentHashMap) e mede via `u(manager, Integer, WallpaperDataBundle, boolean, aod.r97, int)`; `SaveWallpaperDataBundleUseCase` persiste `fontHeights` por cena.
- Com Depth ligado, `DepthSource.depthLayout(region)` entrega ao solver `new Region(region.getBounds())`: o retângulo envolvente da região nativa, sem o sujeito como obstáculo. Alturas observadas nos logs R14 (`CLOCK_DEPTH_SOLVER layout=depth`): `[2.66×5]`, `[1.37×5]`, `[2.86×5]` — uniformes, variando por cena. Com Depth desligado: ex. `[1.58, 1, 1, 1, 1.58]` (adaptação por dígito).
- `DepthPolicy` (rodadas 13–14) garante que cada cena seja medida com o layout pedido e só conta alturas reais como confirmação.
- No processo do Dressroom o solver `aod.fa6` é instalado, mas **nenhuma chamada dele aparece nos logs do editor**: a medição do editor passa por outro caminho (não rastreado). `docs/clock/clock-lifecycle.md`: `LockProfileData` guarda habilitação do stretch e razões de altura serializadas; `ClockStretchData` é um papel separado.
- Fonte própria: eixo `HEGT` 1–1000 com contrato Samsung 804/805 (0,80 em em HEGT 1; +2,189 em em 1000, topo fixo) — `docs/clock/font-axis-report.md`, `AdaptiveClock/AdaptiveFont`.

### 2.3 O que não se sabe (descobrir primeiro)

1. Qual é a relação entre as alturas do solver (1,0–2,9) e o tamanho final do dígito (HEGT efetivo, px)? Qual o teto: o retângulo máximo de `StretchMeasureData` (min/max/default rects), a área móvel (`GetClockMovableAreaRegionUseCase`, `aod.bt2`), ou a própria região de fundo?
2. Por que a região "sem sujeito" produz relógio baixo: o envelope da região nativa (8 retângulos medidos na R8) é pequeno? O solver usa a maior área contígua livre *abaixo do topo fixo*?
3. Onde o editor mede e persiste as alturas (classe/método), e se essa medição consulta a mesma região de fundo.
4. Se existe um modo nativo de "expansão manual vertical" que o Depth hoje inutiliza (o proprietário diz que não consegue puxar), ou se a expansão manual é só horizontal no DZIF.

### 2.4 Plano de implementação

**Fase A — instrumentação, sem mudar comportamento (1 APK de diagnóstico)**

- A1. No hook `fa6.a`, logar uma vez por chamada (`CLOCK_STRETCH_SOLVE`): `scene#`, modo (`depth|samsung`), bounds da região de entrada e da região entregue, número de retângulos, os retângulos min/max/default de `StretchMeasureData` e o `Rect` final, e as alturas de saída. Ler campos por reflexão com fallback "unreadable"; sem pixels.
- A2. Logar a área móvel (`aod.bt2`) e o `WallpaperExpandInfo` (expand offsets) quando disponíveis, com os mesmos `scene#`.
- A3. No SystemUI, após aplicar alturas, logar por slot: altura em px, `HEGT` efetivo (`AdaptiveClock`), `textSize`, bounds do owner (`CLOCK_STRETCH_APPLIED`).
- A4. No Dressroom: rastreamento dinâmico do caminho de medição do editor sem decompilar. Enganchar de forma genérica (`XposedBridge.hookAllMethods`) os métodos públicos das classes cujos nomes são conhecidos (`ClockStretchData`, `LockProfileData`, `StretchMeasureData` setters/getters) e registrar, uma vez por pilha distinta, a pilha de chamadas (apenas nomes de classe/método) quando alturas são escritas. Com permissão para decompilar, substituir por leitura direta do código.
- A5. Coletor: `tools/clock-diag/collect_r15_video_termux.sh` com uma etapa nova "Altura": Depth off → anotar aparência; Depth on → editor, puxar ao máximo, salvar; wake. Pedir 2–3 fotos com sujeitos em posições diferentes.
- Critério de saída: tabela por cena com entradas do solver, saída, alturas aplicadas e o fator limitante identificado (com evidência de log).

**Fase B — política de altura com Depth (lock screen)**

Opções, a escolher pela evidência da fase A (implementar a primeira que resolver):

- B1. **Região de layout máxima**: com Depth, entregar ao solver a área móvel inteira do relógio (área da fase A2 menos widgets/atalhos/notificações), não o envelope da região nativa. Hipótese: o solver estica até o limite livre; como o sujeito será ocluído pela máscara, não precisa ser obstáculo.
- B2. **Pós-solver (preencher até o teto)**: se o solver limitar pela própria região, substituir as alturas de saída por `maxRect`/área móvel (todas iguais), respeitando o teto do `StretchMeasureData`. Registrar `CLOCK_DEPTH_SOLVER fill=on`.
- B3. **Modo do usuário**: opção na página do relógio "Altura com Depth": *Preencher* (B1/B2), *Seguir Samsung* (atual), *Manual* (se o editor permitir puxar verticalmente — fase C). Padrão: Preencher.
- Preservar: expansão manual, alinhamento, collapse/expand nativo, comportamento com Depth desligado (restaura alturas Samsung via `DepthPolicy`). Não escrever preferências OEM permanentes além do que o próprio manager persiste ao remedir.
- Testes de host: política de região (área móvel menos exclusões), seleção de alturas (teto, igualdade, preservação do manual), `DepthPolicy` com o novo modo (cada cena remedida uma vez por modo), regressão de Depth off.

**Fase C — editor (Dressroom)**

- C1. Com o caminho da fase A4, aplicar a mesma política antes da medição do editor (região de layout máxima ou alturas preenchidas), para o preview bater com a lock screen.
- C2. Se o editor tiver controle de altura que o Depth desativa, reativá-lo com Depth ligado (sem permitir que o sujeito volte a ser obstáculo).
- C3. Garantir que salvar persiste as alturas da política e que cancelar não polui a configuração.
- Testes: os mesmos contratos da fase B no lado do editor; teste de não-regressão do acesso restrito do Dressroom ao `ConfigProvider` (só chaves do relógio).

**Fase D — fonte (se necessário)**

- Se o teto real for o eixo `HEGT` 1000 da fonte própria (relógio Apple), avaliar ampliar o intervalo efetivo mantendo o contrato 804/805 para valores ≤1000 (eixo estendido ou master mais alto), sem `scaleY` pós-layout. A fonte Samsung não é alterada.

**Aceite físico do item 2**: com Depth ligado, nas fotos do proprietário, o relógio ocupa a altura disponível (mesma área que o Stretch Samsung ocupava), na lock screen e no preview do editor, sem cortar dígitos, sem sobrepor widgets/notificações, e Depth off volta ao comportamento Samsung.

## 3. Item 3 — relógio atrás da paisagem (montanhas, árvores, prédios), à frente do céu

### 3.1 Relato do proprietário

Quer o relógio entre o céu e a paisagem: atrás das montanhas e não apenas atrás do sujeito, como a Apple faz. Observou que a Samsung já separa céu, paisagem e pessoa nos efeitos de clima do wallpaper (Galaxy AI "Weather"), ajustando cada camada.

### 3.2 O que está verificado

- A máscara atual vem do ObjectCapture (deepsky SDK, `com.samsung.android.app.sdk.deepsky.objectcapture`, backend SRIB/ArcSoft) executado no processo do Dressroom (`DepthProducer`), lida em SystemUI por `DepthSource` (IPC por provider), aplicada com `clipOutPath` e com decisão de legibilidade atômica (5/5).
- `semGetWallpaperBackgroundRegion` é uma região de posicionamento (8 retângulos na R8), não silhueta: inútil como máscara.
- Modelos dentro do APK do Dressroom (inspeção de arquivos, sem decompilar): `assets/V-1.0.15_0015.tflite` (6,5 MB; blocos EfficientNetV2 → classificador, provável sugestão de estilo), `assets/object_detection_model.tflite` (EfficientDet, caixas), `assets/saliency_detection_model.tflite` (saída softmax: mapa de saliência). Runtimes: `libtensorflowlite_jni.so`, `libtensorflowlite_gpu_jni.so`, `libonnxruntime_suggeststyle.so`, `libpatchmatchlib-native.so`. Módulo `weather-api` (kotlin_module) no Dressroom e no AOD. **Nenhum desses modelos é um segmentador de céu/paisagem.** O segmentador do efeito de clima está em outro componente, ainda não extraído.

### 3.3 Plano

**Fase P0 — descoberta no aparelho (Termux, root via `su`, sem ADB, privado)**

Script novo `tools/clock-diag/find_scene_segmentation_termux.sh` que só lista metadados:
- `pm list packages -f` filtrando por `wallpaper|weather|visual|vision|aicore|scene|segment|photoeditor|deepsky|galaxyai`.
- Para cada APK candidato: nomes e tamanhos de entradas `.tflite`, `.dlc`, `.snf`, `.bin`, `.onnx`, `.so` cujo nome sugira `sky`, `seg`, `scene`, `depth`, `weather`, `matting`, `semantic`.
- `dumpsys package` dos candidatos: serviços/providers exportados ou com permissão de sistema relacionados a segmentação/clima.
- Logcat filtrado durante a aplicação de um efeito de clima no editor (tags dos candidatos), para ver quem roda a segmentação.
- Saída em zip privado, como o extrator de APKs. Nada de pixels.

**Decisão após P0 (registrar em `docs/clock/depth-feasibility.md`):**

- **Caminho S (Samsung)**: se houver API/serviço/SDK de segmentação de cena acessível do processo do Dressroom (como o ObjectCapture), integrar como segundo produtor no `DepthProducer`, reaproveitando IPC, cache e identidade de cena. Pré-requisito: contrato confirmado (classe, método, formato de saída, classes semânticas). Licença: uso em runtime de componente do próprio aparelho, sem redistribuir modelo.
- **Caminho L (local)**: se não houver, rodar um modelo leve no processo do app ou do Dressroom:
  - Segmentação de céu (binária) — suficiente para "atrás de tudo que não é céu". Candidatos a avaliar: modelos de segmentação semântica com classe *sky* (ex. MobileNet/DeepLab treinados em ADE20K), 2–10 MB, TFLite GPU.
  - Profundidade monocular — para camadas reais (sujeito à frente do relógio, montanha atrás do sujeito etc.). Referência de pesquisa: Depth Anything V2 **Small** (verificar a licença exata do peso Small antes de qualquer uso; Base/Large têm licença não comercial). Exportar para TFLite fp16, medir tempo no S25 (esperado centenas de ms por foto — aceitável fora do caminho do desenho, uma vez por cena).
  - Requisitos: sem envio de fotos para serviços externos; modelo empacotado ou baixado só com consentimento explícito; tamanho do APK avaliado; licença compatível registrada em `NOTICE`.

**Fase P1 — modelo de camadas e composição**

- Novo tipo de máscara por cena: `SceneMask` com (a) `subject` (ObjectCapture, existente), (b) `nonSky` (paisagem + sujeito) e, se houver profundidade, (c) um mapa de profundidade relativa quantizado.
- Modos na página do relógio: *Sujeito* (atual), *Paisagem* (o relógio fica atrás de tudo que não é céu), *Automático* (escolhe por cena: se a interseção do relógio com o não-céu estiver entre limites, usa Paisagem; senão Sujeito). Com profundidade: plano do relógio escolhido entre o céu e o primeiro plano.
- Composição: mesma via atual (`clipOutPath` do slot inteiro, subtração do caminho de blur Samsung, decisão de legibilidade atômica 5/5, fallback "desenhar inteiro" acima do limite). A máscara `nonSky` costuma cobrir a base dos dígitos: ajustar a legibilidade por modo (ex. permitir até 60% oculto no modo Paisagem, decidido por evidência).
- Identidade e cache: a máscara é presa à cena (token), ao tamanho do display e à rotação; cache por cena (como `DepthSource.RECENT`), sem reaproveitar máscara de outra foto; invalidação em troca de wallpaper. A verificação de conteúdo da textura (R15b) deve se estender à máscara: se a captura usada para segmentar for rejeitada, a máscara também é.
- Reflexo do objeto da frente (pedido R16): com a máscara no shader (textura alfa), a borda do vidro adjacente a um oclusor amostra a cor do oclusor. Fica para depois da P1, compartilhando a mesma textura de máscara.

**Fase P2 — energia e latência**

- Segmentar uma vez por cena, em segundo plano, fora do wake; nunca no caminho do desenho. Medir tempo e memória por foto; teto de memória para cache de máscaras (bitmaps 1-bit ou Region).
- Em cena nova sem máscara pronta: relógio desenhado inteiro (sem oclusão), nunca com máscara de outra foto.

**Testes de host**: decodificação e mapeamento da máscara (crop/escala/rotação), composição por modo, legibilidade, cache por cena, máscara superada descartada, modo Automático, energia (nenhuma inferência no wake). Prancha de host com fundo sintético céu/montanha/sujeito.

**Aceite físico do item 3**: na foto do lago (montanhas ao fundo, pessoa à frente), modo Paisagem: os dígitos ficam atrás das montanhas e à frente do céu, bordas da máscara sem resíduo, sem atraso perceptível no wake, troca de foto da coleção sem máscara errada.

## 4. Ordem sugerida e entregas

1. Fase A do item 2 e fase P0 do item 3 juntas num APK de diagnóstico + os dois scripts Termux. Uma coleta do proprietário.
2. Item 2, fases B e C (com permissão para decompilar o Dressroom, se A4 não bastar).
3. Item 3, decisão S/L, depois P1 e P2.
4. Para cada APK: commit, versionName/code, SHA-256, assinatura, link do artefato do CI, resultados de host, pendências físicas, atualização de `docs/clock/physical-retest.md`.

## 5. Estado do código relevante (para orientação; conferir no HEAD)

- `StretchExclusion` (hook do solver, `remeasure`), `DepthPolicy` (layout por cena, confirmação por alturas reais, rearme limitado), `DepthSource` (máscara por cena, cache `RECENT`, estado `ready/pending/failed`), `DepthProducer` (ObjectCapture no Dressroom), `DepthMask` (mapeamento e legibilidade), `ClockHooks.depthBegin` (clip por slot, recorte vinculado à identidade da máscara), `ConfigProvider.editorCaller` (leitura restrita do Dressroom).
- Material e geometria (não mexer nesta frente): `GlyphGlass` (perfil de lente, `EDGE_FORM` lábio e degrau), `VectorDistance` (distância vetorial, só fronteira), `ClockHooks.GeometryCache.scaled` (campo reaproveitado entre tamanhos).
