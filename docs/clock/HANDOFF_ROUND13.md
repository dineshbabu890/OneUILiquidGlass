# PR #217 — Handoff da rodada 13 (relógio)

Repositório `igorcv88/OneUILiquidGlass`, branch `clock/dzif-native-adaptive-preview`, PR #217 (**draft**: sem merge nem release até aprovação física). Não modificar a draft release `clock-apks`. Escopo: **somente o relógio da lock screen** (notificações, player, AOD de notificações e demais superfícies estão fora).

- HEAD do código: `eda724bf6a59b91f363d2cac0948db7e21c8aadf`.
- APK físico testado: versionName `0.1.131-pr217+geda724bf6a`, SHA-256 `65cd4e4b98136085d720ac8c18c7bf5f81db1f7ac2c28ed83b1d0957a3f469f6`.
- Assinatura inalterada: `e5d68192…0b9257`.

O diagnóstico físico será enviado na próxima conversa, coletado com `tools/clock-diag/collect_r13.sh` (todos os processos, só metadados). Comece lendo este arquivo, `docs/clock/physical-retest.md` (seção da 12ª rodada) e o código citado abaixo. **Não reinicie a arquitetura.**

## Arquitetura atual (resumo para orientação)

### SystemUI (`ClockHooks`)

- **Onde o vidro entra:** hooks no plugin do AOD (`DigitalHorizontal/VerticalClockView`, `ClockNonePaddingTextView`) e no `RecordingCanvas` (drawText/drawPath).
- **Admissão:** `ClockGate.view/owner/phase`. As fases são awake, transition e aod.
- **Material:** `GlyphGlass`, um AGSL `RuntimeShader`.
  - Recebe um campo de distância do contorno (`ContourDistance`) e o backdrop.
  - Óptica em espaço de display: normais por J^-T.
  - Perfil com 19 parâmetros (`ClockSettings`); os 3 controles básicos (%) editam AMPLITUDE, BLUR_SIGMA e INTENSITY.
- **Rotas de backdrop:** A (ImageEngine/manager/live), D (`CaptureBackdrop` via `LayerCapture`, camadas abaixo do SystemUI), B (rim-only sobre o blur de path Samsung), native.
  - Produtor: `LockBackdropSource`, com epoch, retry e descarte de resultado superado.
  - Fallback: `FallbackBackdrop`.
- **Geometria:** `GeometryJobs` faz um job por contorno, com faixa visível prioritária, prewarm limitado e retry. O raster tem limite `MAX_DIMENSION = 256` (`GlyphGlass.rasterize`).
- **Depth:**
  - Máscara: ObjectCapture no Dressroom (`DepthProducer`), lida em `DepthSource`, aplicada com clipOutPath.
  - Oclusão atômica por owner (`ownerOccludes`).
  - Exclusão do Stretch no solver AOD `aod.fa6`, mais nova medição via `aod.ys3` (`StretchExclusion`).
- **Wallpaper rotativo:** token de cena (`WallpaperScene`: `semGetWallpaperSceneId(6,user)` ou epoch de wake) em todas as identidades; captura D só depois de estabilizada; máscara presa à cena.

### Fonte

- `tools/clock-font/build_adaptive_clock_font.py` gera `app/src/main/resources/oulg/clock/oulg_adaptive_clock.ttf`.
- Contornos próprios, MIT: traços de largura constante com fillets e terminais arredondados.
- Eixos fvar `wght` 100–900 e `HEGT` 1–1000, com o contrato Samsung 804/805: 0,80 em em HEGT 1 e +2,189 em em 1000, topo fixo.
- Aplicada por `AdaptiveClock` / `AdaptiveFont`.

### Editor (Dressroom)

- `ClockHooks.installEditor` engancha `ClockManager.loadPlugin/getClockView`.
- O backdrop é `EditorBackdrop`: as views abaixo do relógio na janela do editor e `PixelCopy` de `SurfaceView`.
- Config lida em modo read-only (`ConfigClient.startReadOnly`).

### App

- Página Clock (`ui/ClockSheet`): 3 sliders básicos, 19 parâmetros avançados em grupos recolhidos, indicador de rota e toggle "Data no estilo Apple" (opt-in).

### Testes e CI

- 1333 testes no host (Robolectric hwui/Skia), lint e CI `android-and-contracts`, mais `Sign temporary PR APK`.
- Testes de host **não** são validação física.

## Relato físico após `eda724b` (capturas do proprietário, não versionadas)

1. **Fonte Apple "aberração".**
   - O "2" alto parece pixelado/serrilhado e o desenho geral é rejeitado.
   - Com a fonte **Samsung** original o vidro fica melhor e mais próximo da referência Apple do que com a nossa fonte.
   - Com a fonte Apple, o relógio não preenche a tela ao esticar no editor: está no máximo e não aumenta, enquanto a fonte Samsung fica larga.
2. **Véu esbranquiçado** na frente dos números, mesmo com a fonte Samsung.
3. **Luz artificial fixa vindo do canto superior esquerdo:** brilho não uniforme. Em céu azul uniforme, o esperado é um realce **único, fraco e uniforme ao redor da letra**, responsivo ao fundo (como o vidro líquido da Apple), sem direção fixa.
4. **Refração imperceptível** com Refração em 130%. Não se sabe se está em fallback ou se é a calibração.
5. **Latência:** ao acender a tela, o relógio aparece nativo e o vidro entra só depois de ~1–1,5 s.
6. **Editor:** o preview continua sem vidro.
7. **Depth × Stretch:** com Depth ligado, o editor continua esticando os dígitos individualmente.
8. **Desejo:** o relógio **atrás das montanhas** (camadas da paisagem), não só atrás da pessoa. Hoje só existe segmentação sujeito/fundo.

## Hipóteses técnicas a verificar primeiro (com o diagnóstico)

| # | Sintoma | Hipótese no código | Onde |
| --- | --- | --- | --- |
| 1 | "2" pixelado, bordas serrilhadas em dígitos altos | O campo de distância é rasterizado com no máximo 256 px no lado maior. Um dígito HEGT alto de ~1000 px de display fica a ~0,25 de escala, então meia espessura de poucos texels e rim/bisel em degraus. Medir `CLOCK_GLASS_MATERIAL bevelPx` e a escala do campo. Corrigir com raster proporcional ao tamanho em display (orçamento por memória), possivelmente com campo por eixo em glifos estreitos. | `GlyphGlass.MAX_DIMENSION`, `rasterize`, `ContourDistance` |
| 2 | Véu branco e luz do canto superior esquerdo | Padrões da rodada 12: `lift 0.22` e `sheen 0.22`. O sheen é um gradiente direcional (`lightDir` 236°), e `rim key 0.65` contra `back 0.32` dá assimetria direcional. Tudo isso foi calibrado em fundos sintéticos. Rever para: rim fino quase isotrópico (Fresnel dominante, key≈back), luz derivada do backdrop (luminância/gradiente local) em vez de direção fixa, `lift` próximo de 0 em fundos médios, `sheen` 0 por padrão. Validar em céu uniforme. | `ClockSettings` (padrões), `GlyphGlass` shader (`sheen`, `bright`, `rim/cool`) |
| 3 | Refração invisível | (a) rota B ou discreta, sem textura (ver `CLOCK_ROUTE`, `material=`); (b) `blur 5` + `BackdropBlur` deixam o conteúdo refratado liso, e em céu uniforme não há o que deslocar; (c) `ampPx`/`foldCap` no log. Medir no aparelho com wallpaper de linhas. Considerar refração da região mais nítida (blur menor só na faixa de refração) e magnificação do corpo (lente), sem tubo. | `CLOCK_GLASS_MATERIAL`, `LockBackdropSource.setBlur`, shader |
| 4 | Latência de 1–1,5 s ao acender | (a) Quando `semGetWallpaperSceneId` não retorna valor, o token vira **epoch de wake**, que muda a cada screen-on, e toda textura é recapturada mesmo em wallpaper estático. Usar o epoch **só** para wallpaper rotativo (tipo 3). (b) A captura estabilizada faz 2 capturas e espera 300 ms. (c) Até a textura existir, `continuity()` desenha nativo, não discreto. Ver `CLOCK_SCENE token=w…` e `CLOCK_CAPTURE settled tries=…`. | `WallpaperScene.token`, `CaptureBackdrop.drawNative`, `ClockHooks.continuity` |
| 5 | Editor sem vidro | Confirmar nos logs do processo do Dressroom: `CLOCK_EDITOR_INSTALLED/PLUGIN/CLOCKVIEW/BOUND/GATE/BACKDROP`. Se não houver nenhum, o hook não carregou (escopo LSPosed do Dressroom, nome do processo ou ClassLoader). Se houver `GATE rejected`, ver o motivo. Se houver `editorSurface/editorBlank`, a cena é uma superfície de outro processo. | `ClockHooks.installEditor`, `EditorBackdrop` |
| 6 | Editor estica com Depth | A medição de Stretch do **editor** é feita pelo Dressroom com o próprio código (ex.: `ClockStretchData`/medição em `dress-src`), não pelo `aod.fa6` do SystemUI. `StretchExclusion` só engancha o AOD. Rastrear no APK do Dressroom o solver e a persistência das alturas no editor e aplicar a mesma política (região sem sujeito, mantendo a expansão manual). | `StretchExclusion`, Dressroom |
| 7 | Fonte Apple não preenche ao esticar | A largura da nossa fonte é de 400/1000 em, condensada, contra a fonte stretch Samsung, mais larga. O editor limita pela altura máxima (HEGT 1000), então a caixa fica estreita. Avaliar um master de largura maior (eixo `wdth` próprio ou largura por HEGT), ou a largura que a Samsung usa na medição, mantendo HEGT e wght. Comparar com as métricas da `9_One_Stretch_Clock_H.ttf`. | `build_adaptive_clock_font.py`, `AdaptiveClock` |
| 8 | Relógio atrás das montanhas | O ObjectCapture (deepsky) entrega só sujeitos. Pesquisar no Dressroom/AOD outras segmentações disponíveis (céu/paisagem, "depth" multicamada, `SemImageSegmentation` etc.) e o contrato de uso. Sem ML próprio pesado. Alternativa honesta: máscara "não-céu" via segmentação de céu, se existir API. Não prometer sem contrato verificado. | `dress-src`, `aod-src` |

Prioridade sugerida: 4 (latência), 2 e 3 (aparência do vidro, inclusive com a fonte Samsung), 1 e 7 (fonte), 5 e 6 (editor), 8 (pesquisa).

## Regras que continuam valendo

- PR em draft; nada de merge ou release; não tocar em `clock-apks`; não alterar a assinatura.
- Não redistribuir fontes Apple nem assets KWGT; contornos próprios (MIT); InterNumeric é OFL e não foi adotado.
- Nada de captura de tela inteira com UI, notificações ou superfícies protegidas; logs só com metadados; nenhum pixel de wallpaper em log.
- Preservar: rotas A/D/B/native, ObjectCapture, controles básicos e avançados, display-space (J^-T), Thin–Bold Samsung, data Samsung por padrão.
- Validação física em três etapas; entregar APK assinado com commit e SHA-256; separar testes de host de validação física.
- Preferência do usuário: respostas clínicas e diretas, sem "torcida".

## Como coletar o diagnóstico (proprietário)

Num PC com `adb` e o aparelho conectado (depuração USB ativa):

```bash
bash tools/clock-diag/collect_r13.sh
```

O script grava estado (build, snapshot de flags e parâmetros, ids e tipo do wallpaper, ajustes do AOD) e cinco logs `OULG_CLOCK` de **todos os processos**, um por etapa:

1. material com a fonte Apple;
2. material com a fonte Samsung;
3. Depth;
4. editor;
5. AOD.

Em cada etapa, Ctrl+C encerra a gravação. Compactar a pasta gerada e enviar na próxima conversa.
