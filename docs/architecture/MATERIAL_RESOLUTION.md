# Resolução do material das notificações — auditoria e consolidação (PR #231, rodada 5)

Escopo: só os cartões de notificação (pop-up, tela de bloqueio, central bloqueada e desbloqueada, pílula). Ficam fora deste documento e sem alteração os shaders aprovados (refração, difusão dos pop-ups e difusão da central), o compositor (sfhook) e os defaults aprovados (`shadebodylift` 0.25, `shadediffuse` 0.10/48, `sf.hudiffuse` 0.35/48).

## 1. Os três eixos

| Eixo | Valores | Quem decide (depois da rodada 5) |
|---|---|---|
| Superfície | `POPUP`, `KEYGUARD`, `SHADE`, `PILL` | `MaterialResolver.surface(barState, pill, headsUp, shadeExpanded)` |
| Croma | `SRGB`, `P3`, `HDR` | `MaterialResolver.chroma(colorMode, hdrRatio)`; a elegibilidade fica em `p3Compat` e `hdrRatio` |
| Rota da borda e do corpo | modo 0–4 ou HDR; alfa pré-multiplicado; ganho; blend; lei de composição | `MaterialResolver.edge(...)` e `MaterialResolver.bodyUnder(...)` |

A central é **uma** superfície, bloqueada ou não. O bloqueio muda apenas a origem do fundo: o wallpaper de bloqueio (`LockWallpaperTone`, `LockBackdropSource`) no lugar do app. Isso é responsabilidade de `ShadeTone`/`LockedShadeTone`, não do material. O teste `MaterialResolverTest.surfaceByChromaMatrix` verifica que, para o mesmo croma, a central bloqueada e a desbloqueada recebem a mesma rota.

## 2. Mapa das decisões antes da rodada 5

Linhas em `cf67261`.

| Propriedade | Onde era decidida | Problema |
|---|---|---|
| Elegibilidade P3 | `Eligibility.p3Notification` → `P3EdgeSelection.eligible` em 4 lugares: `HeadsUpHooks` applyP3Mode (~3115), cardCreate (~3640), abertura da central (~1846) e sampleP3Mode (~3102) | A mesma expressão foi copiada quatro vezes |
| Fonte do modo de cor | duas cópias do ternário locked/expanded/query, em sampleP3Mode (~3104) e cardCreate (~3637) | As cópias divergiam: só cardCreate considerava `shadeActiveColorMode` |
| Modo efetivo, ganho 1.5/1.4 e blend PLUS/SRC_OVER | `GlassDrawable.edgeUniforms` (~531), `GLASS_EDGE_DRAWN` (~398), `reportP3Draw` (~460), `GLASS_APPLIED` (~3660) | Quatro recálculos independentes de `effectiveMode` |
| Elegibilidade HDR | `State.applyHdrEdge` (~3110) com `Eligibility.hdrEdge`; ganho em `LiquidGlassShader.hdrEdgeGain`; predicado de desenho dentro de `drawHdrEdge` | O predicado de desenho não era consultável, então os logs não sabiam qual programa desenhava |
| Composição da luz do corpo | implícita em cada shader | P3 e HDR compunham como tela, L(1−B); o sRGB compõe como soma, L |

## 3. Responsável único por propriedade (rodada 5)

- **Rota da borda**: `MaterialResolver.edge`, com constantes compartilhadas por modo e `HDR`. `GlassDrawable.edgeRoute`/`hdrDrawable()` aplica a rota; todos os uniforms, o blend e os logs saem dela.
- **Elegibilidade de croma**: `MaterialResolver.p3Compat` e `MaterialResolver.hdrRatio`. As regras continuam em `Eligibility`, e o resolver é o único ponto de chamada nos renderizadores.
- **Modo de cor do cartão**: `HeadsUpHooks.colorModeFor(view, pill, live)`, usado por sampleP3Mode e cardCreate.
- **Lei de composição da luz do corpo**: `MaterialResolver.Composition`, `bodyUnder` e `exactLight`, espelhados nos dois shaders.
- **Log único da matriz**: `MATERIAL_ROUTE`, com phase, surface, chroma, edge, blend, composition e barState. É emitido em `applyP3Mode` a cada mudança.

## 4. O que **não** foi unificado, e por quê

- **Momento da amostragem de croma.** Continuam existindo quatro canais:
  - a amostra travada no bloqueio (`refreshLockedP3`, nos eventos de barState);
  - a amostra da abertura da central desbloqueada (`shadeActiveColorMode`);
  - a consulta por evento do heads-up, mais o popup watch a 30 Hz;
  - o listener HDR do display.

  Cada um foi ajustado fisicamente contra flashes e atrasos: nada de consulta por cartão no bloqueio, nada de consulta no draw. Juntá-los num único evento mudaria a temporização já aprovada. O que mudou foi o destino: os quatro alimentam a mesma decisão (`applyP3Mode` → `MaterialResolver`).
- **Identidade de superfície para tuning.** `lensSurface`, `popupSurface`, `configSurface`, `keyguardOptics` e o rótulo de `refreshLens` (`HeadsUpHooks` ~3406, ~3776–3846) ainda escolhem parâmetros por superfície, como linegain, glint e flags `surface.*`. Eles dependem da flag de linha `onKeyguard`, que o resolver não recebe. `MaterialResolver.surface` coincide com `keyguardOptics` em toda a matriz (`surfaceFollowsTheKeyguardOpticsRule`). A migração dessas chamadas é a etapa 2, separada para não mexer nos defaults aprovados por superfície.

## 5. Afirmações verificadas

| Afirmação | Veredito | Evidência |
|---|---|---|
| Durante a abertura da central bloqueada os cartões mantêm a óptica do keyguard enquanto barState=1 | Parcialmente refutada | O `SHADE_OPEN` dispara com bar=1 ao acordar o aparelho: `shadeExpanded` é true no keyguard ocioso. Trocar para óptica de central em bar=1 com expanded quebraria a tela de bloqueio. `Eligibility.keyguardOptics` já entrega óptica de central em bar=2 com expanded |
| No P3 a luz do corpo compõe diferente do sRGB | Confirmada | Modo 3 desenha com PLUS sobre a janela; o alfa elevado (rodada 4) soma-se ao alfa da janela, e o SurfaceFlinger tira B·A do fundo. Ganho líquido L(1−B): 37 % da luz com B=0.631 (gens 9/10) |
| No HDR a luz do corpo compõe diferente do sRGB | Confirmada | SRC_OVER pré-multiplicado com A ≥ L: ganho L(1−U), com U o corpo sob a pintura |
| O material da central bloqueada escurece | Refutada (rodada 4, `BODY_PRESENTED`) | Médias apresentada e de origem praticamente iguais (0.634 contra 0.641); a queda do p50 vem do achatamento do blur |
| O wallpaper de bloqueio é escurecido pela Samsung na origem | Refutada | Captura +300 ms com whole 0.433, igual ao valor antes da central; scrims `isShown=false`; o dump do SF mostra alpha 1.0 e matriz de cor identidade |

## 6. Composição exata da luz do corpo

Tela = rgb + U(1 − A). A referência (sRGB, modo 0) soma L com o alfa `a` da borda. Uma rota pré-multiplicada precisa ter rgb ≤ A. Com rgb = E + L′ e A = max(a, max(E + L′)), a tela ganha exatamente L quando:

- L′ = L + U(A − a);
- A = max(a, maxᶜ (Eᶜ + Lᶜ − Uᶜ·a)/(1 − Uᶜ)).

A segunda fórmula é o ponto fixo das retas de inclinação U < 1.

- **PLUS** (P3, modos 2–4): U é o fundo atrás da janela (`bodyIn`, o backdrop medido).
- **SRC_OVER pré-multiplicado** (modo 1 e programa HDR): U é o corpo sob a pintura (`bodyMean`, backdrop após véu e preenchimento). No HDR, E = 0, porque a difusão e a borda ficam fora da cobertura do corpo.
- U é limitado a 0.95. Com L = 0, ou com a luz abaixo do alfa da borda, A = a e L′ = L: o resultado não muda.
- A rota sRGB (modo 0) mantém literalmente a linha aprovada.

## 7. O que ainda diferencia as quatro capturas (não é defeito de croma)

1. **Adaptação à cena.** `BodyLift.adaptiveWeight` aplica peso 0.563 com o fundo azul (média 0.489) e 0.083 com o fundo cinza claro (média 0.631, p90 0.736). É o comportamento aprovado na central desbloqueada para fundos claros e vale igualmente para a bloqueada.
2. **Superfície.** A tela de bloqueio é outra superfície: perfil keyguard, `kglinegain` 0.80 contra 1.30, luz de borda do compositor, sem luz de corpo. No HDR ela não usa o programa HDR (`Eligibility.hdrEdge` exclui bar 1), por definição da PR #226.
3. **Calibração de borda por croma.** P3 usa ganho 1.5 (calibração física entre os modos 2/3/4) e HDR usa `hdrEdgeGain` = √ratio em degraus de 1/8, entre 1.125 e 2.25. São ganhos diferentes por projeto.

Os itens 2 e 3 são decisões de produto já aprovadas. Mudá-las exige validação física separada.

## 8. Matriz de validação física

Para cada célula, registre o `MATERIAL_ROUTE` e um `BODY_PRESENTED` (trace ligado):

| | sRGB | P3 SDR | HDR |
|---|---|---|---|
| Pop-up (bar 0, heads-up) | mode0 · ADDITIVE | mode3 · PLUS | hdr · PREMULTIPLIED_OVER |
| Tela de bloqueio (bar 1) | mode0 · ADDITIVE | mode3 · PLUS | mode3 · PLUS (luz do compositor) |
| Central desbloqueada (bar 0) | mode0 · ADDITIVE (referência) | mode3 · PLUS | hdr · PREMULTIPLIED_OVER |
| Central bloqueada (bar 2) | mode0 · ADDITIVE | mode3 · PLUS | hdr · PREMULTIPLIED_OVER |

O critério é que, com o mesmo fundo, a central bloqueada fique igual à desbloqueada em cada coluna, e que a diferença apresentada − origem (`BODY_PRESENTED`) no P3/HDR seja igual à do sRGB, dentro do ruído da captura.
