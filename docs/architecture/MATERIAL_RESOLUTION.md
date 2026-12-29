# Resolução do material das notificações — auditoria e consolidação (PR #231, rodadas 5 e 6)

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

## 8. Rodada 6 — programa pré-multiplicado compartilhado e despertar

### 8.1 Defeito do despertar (coleta `OULG_PR231_RESOLVER_20261206_232703`)

| t (ms) | Evento | Rota do cartão 2316b21 |
|---|---|---|
| 25295804 (+0) | `KG_WAKE_MATERIAL resume`, `MATERIAL_ROUTE wakeResume` | KEYGUARD, modo −1 → mode0 SRC_OVER (aditivo) |
| 25295847 (+43) | `P3_LOCKED_SAMPLE displayOn mode=7` | mode0 |
| 25296026 (+222) | `P3_LOCKED_SAMPLE settled mode=9` | mode3 PLUS 1,5× |
| 25296036 (+232) | `GLASS_EDGE_DRAWN mode=3`, `compositorLit=false` | primeira borda P3 desenhada |

- **Causa.** O modo de cor do display acompanha o papel de parede de bloqueio. Nesta coleta o papel de parede mudou entre o despertar anterior e este: a banda passou de 0.375/0.441/0.522 (azul) para 0.469/0.461/0.445. O SurfaceFlinger só passou de 7 para 9 depois de o display acender. Entre essa troca e a amostra seguinte, o cartão desenhou a borda aditiva (rgb acima do alfa) num display P3, onde essa luz é cortada. Depois veio o modo 3. As duas versões resultam da rota depender de um modo que muda depois do primeiro quadro.
- **Hipóteses descartadas pelos dados.**
  - Admissão tardia do perfil no SurfaceFlinger: `tag=1` já está presente no primeiro `ROW_FRAME` depois do resume (25295810). O pacote não traz log do lado do SurfaceFlinger para afirmar mais que isso.
  - Preparação do drawable: o drawable estava estacionado (`park`) e foi retomado. Não há recriação nem `GLASS_APPLIED` no intervalo.
- **Correção.** O cartão da tela de bloqueio usa o programa pré-multiplicado compartilhado em todos os modos de cor (`MaterialResolver.programGain`, com `keyguard`). A rota passa a depender só da superfície, e uma troca 7→9 não muda nada do que é desenhado. A amostragem P3 continua existindo para os logs e para a central.

### 8.2 Programa compartilhado (P3 SDR, HDR e tela de bloqueio)

- `HDR_EDGE_SOURCE` virou o único programa pré-multiplicado. Com exposição 1 (P3 SDR e tela de bloqueio) a exposição em luz linear é a identidade e o ombro do lado oposto fica desligado: o programa reproduz a borda SDR (modo 0). Com exposição acima de 1 (HDR) ele mantém o ganho √ratio aprovado.
- **Composição exata de toda a luz** (borda, difusão e corpo), não só do corpo: A = max(a, (E − U·a)/(1 − U)) e rgb = E + U(A − a). Na média, a tela ganha o mesmo que na rota aditiva sRGB. O erro local é (U_médio − U_local)(A − a).
- **U, a cor sob a pintura:**
  - na central, o fundo medido do cartão (`setMeasuredUnder`, captura da abertura) depois do véu e do preenchimento;
  - sem medição, `DEFAULT_UNDER` = 1/3. É exatamente a cor para a qual a calibração física do P3 (1,5× em PLUS) é exata: 1/(1 − 1/3). Sem medição, o programa reproduz portanto a calibração aprovada.
- O modo 3 (PLUS 1,5×) fica só como fallback, para fundos que o programa não desenha (SemBlur, lente amostrada), e para os diagnósticos `edgepremul` 1–4.
- A central e os pop-ups em sRGB continuam no modo 0 aprovado, sem alteração.

### 8.3 Seleção de parâmetros por superfície

- `lensSurface`, `popupSurface` e `configSurface` agora derivam de `MaterialResolver.backdropSurface`. `MaterialResolverTest.backdropSurfaceIsIdenticalToTheFormerSelectors` verifica que o resultado é idêntico ao anterior para todas as entradas.
- A superfície de fundo (flag de keyguard da linha) e o perfil óptico (bar state) divergem só em dois casos, fixados em teste: heads-up recolhido em bar 2 e bar state desconhecido.

## 9. Matriz de validação física

Para cada célula, registre o `MATERIAL_ROUTE` e, conforme o caso, `PREMUL_EDGE_DRAWN`, `HDR_EDGE_DRAWN` ou `BODY_PRESENTED` (trace ligado):

| | sRGB | P3 SDR | HDR |
|---|---|---|---|
| Pop-up (bar 0, heads-up) | mode0 · ADDITIVE | premultiplied · OVER | hdr · OVER |
| Tela de bloqueio (bar 1) | premultiplied · OVER | premultiplied · OVER | premultiplied · OVER |
| Central desbloqueada (bar 0) | mode0 · ADDITIVE (referência) | premultiplied · OVER | hdr · OVER |
| Central bloqueada (bar 2) | mode0 · ADDITIVE | premultiplied · OVER | hdr · OVER |

Critérios:
- com o mesmo fundo, a central bloqueada igual à desbloqueada em cada coluna;
- P3 igual a sRGB, com HDR diferindo só pelo ganho de exposição;
- no despertar, uma única versão da superfície desde o primeiro quadro.

## 10. Rodada 7 — investigação antes de nova correção (coleta `OULG_PR231_R6_20261207_001056`)

Esta rodada não altera nenhum material, padrão ou rota. Ela entrega diagnóstico, instrumentação e uma comparação controlada. Os achados estão separados por tipo de evidência.

### 10.1 Despertar: onde o intervalo de 160–223 ms está (log)

Wake de t=27933490 (os outros quatro seguem o mesmo padrão):

| Δ após display ON | Evento |
|---|---|
| +0 ms | `KG_WAKE_DISPLAY state=2` |
| +59 ms | `MATERIAL_ROUTE phase=displayOn` (SRGB, premultiplied) |
| +150…+193 ms | rows em `rowVis=4 rowA=0.00`, com `rowTy` 1220→1312→1444→1665 (o SystemUI as move enquanto ainda estão invisíveis) |
| +196 ms | `KG_WAKE_MATERIAL resume`, no pre-draw do primeiro frame visível |
| +209 ms | primeiro frame mostrado: `rowA=0.33`, `rowTy=1749` |
| +227 ms | `rowA=0.81` |
| +245 ms | `rowA=0.98` |
| +260 ms | `rowA=1.00` |

- **Fato (log):** o intervalo entre display ON e resume é o reveal nativo do SystemUI. A região não chega atrasada em relação ao conteúdo: o resume acontece no mesmo pre-draw em que a row passa a ser mostrada.
- **Fato (código):** enquanto a row está INVISIBLE, o `RenderNode` dela não desenha, e o `BackgroundBlurDrawable` só registra a região quando é desenhado. Pré-armar a região antes desse frame não teria efeito no compositor. A hipótese de "região um frame atrasada" fica sem suporte no Java.
- **Ainda não medido:** o que o compositor executa nos três frames de fade (0.33 → 0.81 → 0.98). O fade nativo dura cerca de 50 ms, e é nessa janela que o clarão precisa ser localizado. O pacote não tem dado por frame do material Java nem do SF.

### 10.2 Instrumentação adicionada

- **Compositor** (`sfhook/oulg_sf.c`), com `debug.oulg.trace=1` definida **antes** do início do SurfaceFlinger. A biblioteca lê a propriedade uma vez, no construtor; desligada, nada é aplicado nem exportado.
  - Patch GOT de `glAttachShader` e `glUseProgram`, com funções estáticas e também via `eglGetProcAddress`.
  - `SF_LIFT_COMPILED` no shader que compila com o lift: `bits` (1 = hl, 2 = kl) e os valores efetivos.
  - `SF_LIFT_USE` com timestamp CLOCK_MONOTONIC quando um programa com lift é usado após ≥120 ms de silêncio.
  - `SF_LIFT_BIND` para cada um dos 8 binds seguintes do bloco (os primeiros frames visíveis, um a um).
  - `SF_LIFT_BURST` com a contagem de usos do bloco.
  - Escopo: um bind de programa é uma chamada de desenho daquele programa, não a prova de que um card com tag 1 estava nela, porque a seleção de perfil acontece por pixel na GPU.
  - Até aqui, a única prova de compilação era a linha `CLEAR_OPTICS` no início do SF, ausente do pacote. `debug.oulg.sf.clear` publica só os modos (`hu:1,kg:1`), não o lift.
- **SystemUI:** `KG_WAKE_FRAME` nos 12 pre-draws após cada resume, com:
  - `t` (uptime, o mesmo relógio do SF), `sinceOn`;
  - alpha dos ancestrais, `fade` e `regionAlpha` enviados à região, `px` mostrado/pedido, `tag`, `untag`, `stacked`, `ty`;
  - o material que o vidro desenhou: `gain`, `p3Compat`, `keyguard`, `bodyLight`, `under`.
- **`tools/wake-timeline.py LOGCAT`:** alinha `KG_WAKE_*` e `SF_LIFT_*` por display ON e informa quando o trace do SF não estava ativo.

### 10.3 Central bloqueada: comparação controlada (fórmulas do código, mesmo fundo)

`tools/locked-shade-continuity.py --log LOGCAT --view a2ffc80` sobre a coleta é um gêmeo das fórmulas. Não é medida do display; o lado KG não inclui as camadas Java do card KG.

| Abertura | Barra | Luma RGB do fundo | mean/p90 das linhas do card | Δ KG (SF: perfil 1 + kclift 0.35) | Peso | Δ shade (Java) | Lacuna KG − shade |
|---|---|---|---|---|---|---|---|
| g9/10/16 | 0 | 0.405 | 0.51/0.66 | +0.118 | 0.29–0.32 | +0.006…+0.008 | +0.11 |
| g11/12 | 2 | 0.433 | 0.44–0.45/0.45–0.46 | +0.120 | 0.73–0.76 | +0.038…+0.040 | +0.08 |
| g13/14 | 2 | 0.462 | 0.68–0.69/0.76–0.77 | +0.122 | 0.01 | −0.017 | +0.14 |

Fatos de código que explicam a tabela:

1. **Adaptação à cena, não croma.**
   - O peso depende só de `mean`/`p90` das linhas do card. O modo de cor não entra em `BodyLift`.
   - A captura é convertida para sRGB por `Bitmap.getPixels` (o bitmap guarda o espaço de cor do shot); só cores fora do gamut sRGB saturam.
   - As gens 11 e 13 têm papéis de parede diferentes: a cor média da tela inteira mudou de 0.375/0.441/0.522 para 0.469/0.461/0.445, junto com a troca 7→9. A diferença entre elas é, portanto, de cena.
2. **O KG não adapta; o shade adapta.**
   - O kclift do SF soma cerca de +0.09…+0.12 a qualquer fundo entre 0.2 e 0.8.
   - O lift Java vai a 0 a partir de luma efetiva 0.75 e é limitado pela legibilidade (`shadecap` 0.55 com texto claro): acima de corpo 0.55 não há espaço, mesmo com peso 1.
   - Na transição KEYGUARD→SHADE_LOCKED, a perda de luminância no corpo é de +0.08 a +0.14 por construção.
3. **Dois fundos na mesma decisão.** Com `shadelocal=0` (padrão), o RGB do lift e o `measuredUnder` vêm da tela inteira (`wholeColor`), e o peso vem das linhas do card. Na g13: RGB 0.462 contra mean 0.677. Não foi alterado, porque mudaria o shade desbloqueado aprovado.
4. **O peso acompanha o trajeto do card.**
   - Durante a abertura, `measureBody` lê a faixa da captura estática na posição atual do card (y 1323→273). Na g13 o peso vai 0.505 → 0.913 (faixa escura no meio do trajeto) → 0.013 (topo claro). O "0.505 no primeiro frame visível" é a primeira posição, não um valor velho.
   - O `HOLD` de 0.05 não segura variações dessa ordem; o `GlassDrawable` suaviza a mudança.
5. **O painel não difere.** `PANEL_BLUR_POLICY` mostra cor 0→0 e o mesmo raio nativo em bar 0 e bar 2; `paneldim` não atua.

### 10.4 Direções para decisão (não implementadas)

- **(a) Continuidade com o KG.** Na central bloqueada, um lift equivalente ao kclift do SF, não adaptativo: `k` = kclift, aplicado ao corpo, sujeito só ao teto de highlights. Isso fecha a lacuna de +0.08…+0.14, mas abandona o critério de legibilidade da central para essa superfície.
- **(b) Equivalência com a central desbloqueada.** Manter o lift adaptativo e fixar o peso por abertura, medido na posição final do card, em vez de por frame no trajeto. Isso remove a modulação durante a abertura e mantém a lacuna com o KG.
- **(c) Coerência de medição.** Usar a mesma faixa (linhas do card) para peso e RGB na central bloqueada. Esse é o item 3 acima, restrito a bar 2 para não tocar a central desbloqueada.

(a) e (b) são escolhas de produto conflitantes. Os números acima servem para decidir antes de qualquer APK de correção.

### 10.5 Coleta para a próxima rodada

1. Definir `debug.oulg.trace=1` e reiniciar o SurfaceFlinger manualmente (ou reiniciar o aparelho), conforme o procedimento de recuperação de sempre. Nada aqui reinicia o SF.
2. Fazer de 3 a 5 wakes com notificações no bloqueio e filmar a tela.
3. Rodar `tools/wake-timeline.py` no logcat. Para cada wake, procurar `SF_LIFT_COMPILED kl=0.350` e verificar se o primeiro `SF_LIFT_USE` coincide com o `KG_WAKE_FRAME frame=0`.

### 10.6 Alternativa C: uma base espacial para todas as decisões (investigação, rodada 7b)

Decisão do usuário: (a) não será solução definitiva. Nenhuma rota óptica exclusiva da central bloqueada. O kclift serve como referência óptica.

Substituída em 28/12/2026 a pedido do usuário: a central sobre o bloqueio usa o clareamento das notificações do bloqueio (`LockedPullBody`), do puxão até aberta. O restante da superfície continua o da central. Limite: a luz é uma só para o corpo inteiro, calculada na cor média medida; o compositor a calcula por pixel, então regiões muito claras do papel de parede recebem um pouco mais que no bloqueio.

**Três bases espaciais numa mesma decisão de card** (código):

| Decisão | Base atual | Onde |
|---|---|---|
| Estilo claro/escuro, véu (`shadecap`/`shadelift`), cor do texto (`textswap`) | tela inteira (`grid.whole()`), ou a paleta da abertura | `shadeTone` → `setTone` → `VeilMath.material` |
| Cor do lift e `measuredUnder` | tela inteira (`wholeColor`), com `shadelocal=0` | `measureBody` |
| Peso do lift (`adaptiveWeight`) e teto de highlights | linhas da view: `y..y+getHeight()` (403) | `measureBody` |
| Área efetivamente desenhada | `mActualHeight` menos os clips (216 na coleta) | não usada por nenhuma decisão |

**G13 com as regras atuais aplicadas a cada base** (`MaterialBasisTest` fixa os números):

| Base | mean/p90 | Classe | Troca de estilo | Véu necessário | Peso | Folga sob `shadecap` |
|---|---|---|---|---|---|---|
| Tela inteira | 0.46/0.59 | escuro | não (nativo, texto branco) | 0 | — | — |
| Linhas do card | 0.68/0.76 | claro | sim (vidro claro, texto escuro) | 0.188 | 0.013 | 0 |

- O lift desliga porque o fundo do card é claro (peso 0.013 e folga 0). Ao mesmo tempo, o texto continua branco e sem véu, porque a cena inteira é média.
- Contraste estimado do texto branco sobre um corpo de luma 0.65: 2.44:1, abaixo de 4.5:1.
- **Resposta à pergunta do usuário:** quando a medição local é clara o bastante para zerar o lift, a combinação material escuro com texto branco não é adequada pelas próprias regras do módulo. Na base do card, essas regras escolheriam vidro claro com texto escuro, ou, sem `textswap`, um véu de 19% que traz o corpo a 0.55 (o teto `shadecap`).
- **`shadecap`** não interfere de forma errada. Ele é o teto de legibilidade do corpo sob texto claro, e lift e véu o aplicam de forma coerente, mas sobre bases diferentes:
  - o véu o aplica à tela inteira (0.46 < 0.55, então nenhum véu);
  - o lift o aplica ao RGB da tela inteira (folga 0.105), com o peso das linhas do card (0.013).
  - O resultado é que nenhum dos dois atua, e o corpo fica em 0.65 sob texto branco.

**Geometria.** A view tem 403 px e o fundo desenha 216 (`mActualHeight`). O peso lê 187 linhas que não estão sob o card. A coleta atual não registra a faixa desenhada; a rodada 7b passa a registrá-la.

**Instrumentação 7b:** `MATERIAL_BASIS` (trace), uma linha por posição do card. Avalia as mesmas regras nas bases `whole`, `view` e `drawn` e registra mean, p90, RGB, classe, troca de estilo, véu necessário, peso, corpo sob as camadas do card, folga sob `shadecap` e contraste do texto nativo. Registra também o que foi aplicado (peso, véu, troca). Não muda nada desenhado.

**Direção (C), para decidir com a coleta da 7b.** Uma única base por card, a faixa desenhada, para estilo, véu, texto, cor e peso, na arquitetura compartilhada:
- O ponto em aberto é a central desbloqueada aprovada. Ela usa a tela inteira para o tom por decisão anterior: um card sob uma nuvem do papel de parede ficava mais escuro que os vizinhos (26/10).
- A coleta da 7b mostra se, na central desbloqueada, as bases `whole` e `drawn` concordam em classe e véu. Se concordam, a mudança é neutra ali. Se não concordam, é preciso manter a coerência da pilha: por exemplo, a classe decidida pela cena e o véu e o lift pela faixa desenhada.

### 10.7 Alternativa B: estabilizar a abertura (avaliação)

Peso do card `a2ffc80` por abertura (log R6):

| Abertura | Barra | Peso na abertura | Faixa < 400 ms | Final (y) | Luz no corpo, mín–máx |
|---|---|---|---|---|---|
| g10 | 0 | 0.31 | 0.31–0.31 | 0.31 (1620) | 0–0.023 |
| g11 | 2 | 0.754 | 0.567–0.754 | 0.701 (273) | 0–0.056 |
| g13 | 2 | 0.505 | 0.083–0.913 | 0.023 (273) | 0–0.047 |
| g17 | 0 | 0.306 | 0.154–1.0 em 7.7 s | 0.109 (1849) | 0–0.069 |

- Na central desbloqueada o card quase não se desloca na abertura, e o peso é estável.
- Na central bloqueada o card sobe de y≈1323 até 273 sobre uma captura estática. Na g13 o corpo acende até 0.047 no meio do trajeto e termina em 0.007. A modulação vem do trajeto, não do conteúdo.
- A g17 mostra a adaptação posterior que precisa continuar: as reamostragens com o card parado mudam o peso conforme o conteúdo.
- **Proposta B:**
  - enquanto o card se move na abertura (y mudando, dentro de `BODY_OPENING_MS`), o peso não é remedido; vale o lift nulo ou o valor de entrada;
  - quando o card para, mede-se uma vez na posição final e entra a rampa normal;
  - as reamostragens seguintes não mudam.
- Isso torna a abertura monotônica sem tocar na adaptação ao conteúdo. É independente de C e combinável com ela.

## 11. Rodada 8: correções (coleta `OULG_PR231_R7B_20261207_080822`)

### 11.1 Pisca no despertar: medição no vídeo

- `wake.mp4` foi analisado quadro a quadro (gravação com taxa variável, ~8–9 ms entre quadros). Foi medido o corpo do cartão numa área sem texto, `(450,925)–(570,995)` em 720×1560.
- Os tempos abaixo contam a partir do primeiro quadro com o cartão (vídeo 9,802 s):

  | t (ms) | corpo RGB | desvio padrão | leitura |
  |---|---|---|---|
  | 0 | 138/147/173 | 23,2 | texto e borda; fundo nítido, sem desfoque |
  | 9–101 | 137/147/174 | 13,8 | desfoque presente, sem o material do perfil 1 |
  | 110–142 | 165/172/195 | 9,6 | material e lift do compositor |
  | 151–159 | 138/147/173 | 13,3 | **recaída**: desfoque sem material (2 quadros) |
  | ≥168 | 165/172/194 | 9,4 | material estável |

- O marcador `WAKE_VIDEO_START` é o lançamento do `screenrecord`, não o primeiro quadro: o cartão aparece 190 ms antes do `KG_WAKE_FRAME frame=0`. Isso equivale à latência de início da gravação. O alinhamento usa o evento visível, não o marcador.
- **Causa:**
  - o cartão do bloqueio tem 1340×216 px, raio 108 e etiqueta do perfil 1 em 107,34;
  - ele é desenhado sob o zoom do despertar, com escala de ancestral de 0,95 a 1;
  - `BackgroundBlurDrawable` entrega ao compositor o retângulo transformado em pixels inteiros e o raio sem escala;
  - Skia limita o raio à metade do lado curto (`floor(216·s)/2`), e o valor limitado não carrega etiqueta;
  - sem perfil decodificado, o compositor aplica blur comum.
- A recaída de 151–159 ms é o arredondamento do retângulo oscilando em torno de 214/215 px. O padrão intermitente confirma a hipótese geométrica.
- **O Java atribuía a iluminação ao compositor sem que o perfil fosse decodificado:**
  - `tag=1`, `regionAlpha=255`, `bodyLight=0.000` (kgSharedOptics);
  - `scaled=true` não remove a etiqueta de cartões com lente (`setScaled` retorna cedo);
  - durante ~110 ms nenhum dos lados iluminou o corpo.
- **Correção (`BackgroundBlurBridge.tagCap`/`setAncestorScale`):**
  - aplica-se só ao perfil 1 do bloqueio; pop-ups (perfil 0) e Now Bar ficam inalterados;
  - a etiqueta é calculada sobre `min(raio, (floor(curto·s) − 1)/2)`, isto é, o raio que cabe no retângulo escalado, com 1 px de folga para o arredondamento;
  - a reconstrução só acontece quando o raio inteiro muda (poucas vezes por despertar);
  - o primeiro desenho aprende o lado curto;
  - teste: para s ∈ [0,90; 1), a etiqueta fica ≤ metade do lado arredondado e a fração permanece em [0,30; 0,45].
- **Limite:** o quadro 0 (fundo nítido, ~9 ms) é a região chegando ao compositor um quadro depois do conteúdo. Esse quadro não foi alterado.
- **Trace:** o `KG_WAKE_FRAME` passou a registrar `uptime=`, `sx`, `sy`, `ancestorScale`, `short`, `sent`, `tagCapped` e `tagSafe`.

### 11.2 Central bloqueada: alternativa C com B (`CardBasis`)

- **Base única:**
  - cor, classe de luminância, véu, lado do texto, cor do lift e peso do lift vêm das mesmas linhas da captura;
  - essas linhas são as que os fundos desenham (`mActualHeight` menos `mClipTopAmount`/`mClipBottomAmount`);
  - com `shadelocal=0` (padrão), vale a união das faixas desenhadas dos cartões parados da abertura: um material único para a pilha, como na leitura da tela inteira (caso da nuvem, 26/10);
  - com `shadelocal=1`, cada cartão usa a própria faixa.
- **B (retenção):**
  - um cartão em movimento não decide nada;
  - na abertura, até ficar 150 ms parado, vale a captura inteira (base provisória, como antes, agora também para o peso e a cor do lift);
  - depois de decidido, a leitura é mantida enquanto ele se move de novo (rolagem);
  - parado, é relido a cada quadro, de modo que reamostragens do fundo continuam adaptando (limiares de classe e `BodyLift.HOLD`);
  - um `invalidate` agendado garante a releitura quando o cartão para sem novo desenho.
- **Intensidade do corpo (`BodyLift.weightFor`):**
  - vidro claro escolhido sobre fundo claro (troca para texto escuro) recebe o lift inteiro, limitado apenas por `HIGHLIGHT_CEIL` no p90;
  - nesse caso o lift só aumenta o contraste do texto escuro;
  - texto claro e o vidro claro nativo do tema claro mantêm `adaptiveWeight`;
  - não há lift novo nem regra que dependa do estado bloqueado.
- **Geração 19 (fundo 0,710/p90 0,796), estimativa pelas fórmulas:**

  | Item | Antes | Agora (base desenhada) |
  |---|---|---|
  | Material | escuro, texto branco a 2,22:1 | vidro claro (`shadelightglass` 0,18), texto escuro |
  | Peso do lift | 0,03 | 1 |
  | Lift (k 0,25) | — | ≈ +0,07 de luma, dentro do teto de realces |
  | Corpo total | — | ≈ +0,12 sobre o fundo; a referência kclift do bloqueio é +0,09…+0,12 |

- **Central desbloqueada (geração 11):**
  - classe e véu são iguais nas duas bases;
  - o peso passa de 0,474 para ~0,43, com transição suave;
  - a cor do lift passa a ser a do que está atrás do cartão (mais azul nesse fundo).
- **Risco declarado:**
  - no tema escuro, uma central desbloqueada sobre app claro que troque para vidro claro passa a receber o lift inteiro;
  - esse caso não constava da aprovação.

### 11.3 Identificação do compositor

- **Por que o R7B não teve `SF_LIFT_*`:**
  - o pid do SF não mudou durante a coleta (25687) e `trace_original` estava vazio;
  - a biblioteca lê `debug.oulg.trace` só ao carregar, e o valor não era 1 nesse momento;
  - com o binário anterior não há como distinguir um binário antigo de um novo com o trace desligado.
- **Identificação adicionada:**
  - **Optics 25:**
    - `SF_BUILD id=<versão>/o25/t2/<src>/<traceOn>` é registrado sempre que o processo `surfaceflinger` carrega a biblioteca;
    - o mesmo carregamento grava `/data/misc/surfaceflinger/oulg_build` com `pid`, `start`, `version`, `optics`, `trace`, `src` e `traceOn`;
    - `src` é o sha256 (12 caracteres) de `oulg_sf.c`, `refract.h`, `relocs.h` e `health.h`, e não o commit: as mesmas fontes geram o mesmo binário, e uma atualização só do APK não pede reinstalação.
  - **`debug.oulg.sf.clear`:**
    - novo formato `hu:<m>,kg:<m>,hl:<lift>,kl:<lift>,o:25,t:2`, com os lifts efetivamente emitidos (0 quando a família não emite);
    - uma biblioteca anterior publica só `hu/kg`.
  - **`oulg-live.sh status`:**
    - mostra `bundled_src_id`/`installed_src_id`, `sf_build_current` (1 só se `oulg_build` for deste pid/start), `sf_build_file` e o `sf_loaded` já existente (inode mapeado);
    - leitura: instalado e não reiniciado = `sf_loaded=0`; biblioteca antiga em execução = `sf_build_current=0`; nova com trace desligado = `sf_build_current=1` e `traceOn=0`.
  - **Versões:** `version.prop` passou para v0.46.0/47. Não foi criada propriedade nova (registro e SELinux).
- **Relógios:**
  - o `t=` do cabeçalho do Probe é `elapsedRealtime`;
  - os payloads `KG_WAKE_*` agora levam `uptime=` (`uptimeMillis`), que é o `CLOCK_MONOTONIC` do SF;
  - `tools/wake-timeline.py` alinha só por esses valores e valida que cabeçalho − uptime é constante: no R7B, 12 657 308…12 657 310 ms em 84 linhas, e as diferenças de época e de uptime concordam em até 1 ms.

## 12. Rodada 11: a central sobre o bloqueio é a superfície da central desbloqueada (coleta `OULG_PR231_R10_20261207_160337`)

Objetivo de produto: a central aberta sobre o bloqueio tem de ser igual à central desbloqueada, usando a mesma superfície.

### 12.1 Rejeição da R10 (build confirmado: `MODULE_IDENTITY verdict=MATCH path=same`)

- **Cartões:** o véu de referência puxava o corpo para a cor média da faixa do papel de parede na origem (no Obelisco, pele e camisa). Resultado: uma nuvem marrom no centro dos cartões.
- **Relógio:** a data aparecia duas vezes. Esta seção atribuía isso à rota do blur do painel; a atribuição estava errada (ver §13). A rota do painel anulava, sim, o `SemBlurInfo` da janela da central em toda a barra 1 (`LOCKED_PANEL_ROUTE change=native->layer reason=barState requested=0`), e foi revertida por isso, mas o relógio não dependia dela.
- **Remoção:** as rodadas 9 (retenção do material do bloqueio) e 10 (rota do painel, véu, sondas) foram removidas. O pedido de blur do painel nunca mais é retido.

### 12.2 O que diferia da central desbloqueada (coleta R8, g20 desbloqueada × g15 bloqueada)

| | Central desbloqueada | Central bloqueada (R8) |
|---|---|---|
| superfície | `SHADE`, fundo compartilhado | `KEYGUARD` durante todo o puxão (barra 1), lente e óptica do bloqueio, perfil 1 |
| composição | `edge=mode0`, `ADDITIVE` | `premultiplied`, `PREMULTIPLIED_OVER` |
| tom | adaptativo desde o 1º quadro (`shared-commit`) | só na barra 2, `source=sample` |
| cabeçalho, escurecimento do painel | seguem a cena | mantidos |

Na barra 1, `shadeExpanded` também é verdadeiro com o bloqueio em repouso, então não indica o puxão. O puxão é identificado pelo próprio blur do painel: raio nativo maior que 4 (R10: 9 → 28 → 52 nos primeiros ~70 ms, ~110 ms antes de `BAR_STATE 2`).

### 12.3 Correção

`LockedShadeTone.surfaceBar` resolve a barra de material de cada cartão como `BAR_SHADE` quando a central está aberta sobre o bloqueio. Isso vale na barra 2 expandida e na barra 1 com o painel engatado. Todas as decisões por cartão leem essa barra:
- superfície, óptica do bloqueio, lente;
- fundo compartilhado, superfície do fundo;
- P3 e HDR;
- caminho do drawable, empilhamento, corte do fade e tom de linhas órfãs.

A flag `mOnKeyguard`, que a Samsung mantém nas linhas, é lida como falsa nessa superfície.

O tom adaptativo começa no próprio puxão, com `LOCKED_SHADE_SURFACE` registrado:
- a grade do papel de parede medida pelo relógio é aplicada no primeiro quadro;
- a captura da abertura a substitui quando chega.

O cabeçalho e o escurecimento do painel seguem a cena, como na central desbloqueada. Não se aplica à central bloqueada:
- a paleta guardada para a próxima abertura desbloqueada;
- o QS, cujas páginas compartilham o app.

O bloqueio em repouso e o despertar não mudam: com o painel sem blur, a barra 1 continua `KEYGUARD`.

### 12.4 Limites

- O fundo é o papel de parede borrado, e não um app. Mesmo material, conteúdo diferente atrás.
- Um puxão que não chega a abrir troca a superfície enquanto o painel estiver engatado e a devolve ao soltar.
- A superfície troca com o painel ainda quase nítido. Desde 28/12/2026 a região do cartão completa o desfoque até o painel alcançar o do bloqueio (`LockedPullBlur`).
- **Superado em parte em 28/12/2026 (pedido do dono):** com a lente do bloqueio ativa no compositor, o cartão mantém essa lente (perfil 1) do puxão até a central aberta sobre o bloqueio (`LockedShadeTone.holdsLock`): todas as decisões do cartão leem o bloqueio (`State.cardBar`, `State.rowKeyguard`), inclusive a borda Java de `kgsharedoptics`. A região do painel é mantida em primeiro na lista (`BlurRegionOrder`): desenhada depois, desfocaria a lente pronta. Tinta do texto, cabeçalho e painel seguem as regras acima. `LockedPullBlur` e `LockedPullBody` ficam para os cartões que não a mantêm (player de mídia, lente do bloqueio desligada).
- O bouncer também engata o blur do painel. Os cartões sob ele tomam a superfície da central, cobertos pelo bouncer.

## 13. Rodada 12: o blur de relógio do Samsung sob o vidro do módulo (capturas R10 e R11)

### 13.1 Evidência

- Nenhum arquivo de `clock/` mudou entre R9 (`bd16c67`) e a R11. O #229 (ciclo de vida do `ClockPathBlur`) já estava nas builds R8 e R9, com o relógio correto.
- R8 e R9: `nativeBlur=false` em todas as linhas, `material=refraction route=capture:belowSystemUi`.
- R10, desde a primeira linha da captura: `nativeBlur=true` (campo `u` do relógio abstrato do AOD, o efeito de blur do relógio do editor da tela de bloqueio), `CLOCK_DEPTH_BLUR_PROBE policy=subtract`, `CLOCK_SHADER_APPLIED … nativeBlur=replaced` e `SEM_BLUR_FOREIGN … FrameLayout … caller=aod.tx0.b<aod.cq0.c<aod.cq0.b info=set`. O módulo só lê esse campo.

### 13.2 Causa

Com o efeito ligado, o Samsung põe um `SemBlurInfo` no contêiner `lock_clock_blur`, recortado pelos contornos nativos dos dígitos e da data. O módulo desenha o corpo opaco por cima, mas:

- onde o Depth recorta o vidro (o sujeito), aparece o blur do Samsung, escuro e sem refração;
- a data do módulo é escalada (70 %), e o recorte do Samsung segue a data no tamanho nativo: uma data grande borrada atrás da pequena.

### 13.3 Correção

`SamsungClockBlur`: no guard de `semSetBlurInfo`, o pedido do Samsung no contêiner `lock_clock_blur` chega ao setter como `null` enquanto o vidro do relógio do módulo estiver ativo no SystemUI (plugin vinculado, `CLOCK_GLASS` ligado). As chamadas do próprio `ClockPathBlur` são marcadas (`applying`) e passam. O último pedido do Samsung fica guardado e é devolvido quando o vidro é desligado ou o plugin se desconecta (`reconcile`). No editor, o Samsung continua dono.

Com isso, `samsungBody` (rota B `samsungBlur`) só vale no editor; no SystemUI a rota B usa o corpo do módulo, como em R8/R9. `CLOCK_SAMSUNG_BLUR action=replaced|suppressed|restored` e `CLOCK_DATE_NATIVE_COLOR alpha=` ficam no log.

### 13.4 Limites

- A pintura do Samsung continua no modo do efeito (corpo a alfa 127). O módulo já a substitui por um corpo opaco nas rotas de refração e B. Numa transição em que o módulo desenha só a borda (`discreet`) ou recusa o quadro, o dígito fica translúcido, sem o blur atrás.
- Se a data nativa vier translúcida nesse modo, `CLOCK_DATE_NATIVE_COLOR` mostra; a data do módulo não é corrigida às cegas.
- O atraso de iluminação de uma notificação que chega no bloqueio não aparece em nenhuma captura (R8–R10 não têm chegada; todos os `OPTICS` do bloqueio são de cartões já existentes). Os cartões do bloqueio são lente: escala e fade não tiram a etiqueta deles (`BackgroundBlurBridge.update`, `scaled && !lens`). Não há correção nesta rodada.

### 13.5 Coleta R12 (`OULG_PR231_R12_20261207_182635`) e correções

- **Blur do relógio do Samsung:** `CLOCK_SAMSUNG_BLUR action=replaced` 22 vezes, sem data dupla; a rota do relógio ficou `refraction` com `capture:belowSystemUi` em todos os despertares. A data nativa vem a alfa 127 nesse modo (`CLOCK_DATE_NATIVE_COLOR alpha=127`); a data do módulo aplica o próprio alfa sobre ela.
- **Papel de parede rotativo:** cada bloqueio alterna duas cenas (`s9c13355f`, `scd08b64e`). O modo Depth automático escolhe `sky` para uma e `objectCapture` para a outra. Isso muda o relógio entre bloqueios por desenho.
- **Instabilidade real do relógio:** a cada puxada da central sobre o bloqueio, o modo Depth trocava na mesma cena (`objectCapture`, `none reason=foregroundLegibility subjectHidden=59%`, `sky`, em 100 ms), medido sobre o relógio em movimento. Correção: `ShadeOverLock`; com a central puxada ou aberta sobre o bloqueio (`LockedShadeTone.clockFrozen`), a decisão do Depth é a de repouso; ao soltar, mede-se de novo.
- **Iluminação das notificações na central sobre o bloqueio:** a abertura começava com a captura inteira (`source=grid`, peso 0,444–0,566) e, quando o cartão parava, trocava para as linhas da pilha (`source=card`, peso 0,081–0,190): a segunda iluminação. Essas linhas mudam quando a pilha cresce ou cai noutra parte da foto. Correção: sobre o bloqueio, a base é o papel de parede inteiro (`LockedShadeTone.wallpaperBasis`, `source=wallpaper`) do primeiro ao último quadro. A central desbloqueada mantém a base da pilha.
- As notificações de teste do coletor (pacote shell) não aparecem no bloqueio; a chegada no bloqueio ocioso continua sem coleta. O coletor agora abre uma janela para chegadas reais.

### 13.6 Coleta R12b (`OULG_PR231_R12_20261207_191344`): o relógio a cada despertar

- Em todos os 9 despertares o relógio subiu com as alturas 2,375 (`CLOCK_WAKE_GEOMETRY layout … owner=1249x1115`) nas duas cenas, cujas alturas Depth confirmadas são 2,068 (`CLOCK_STRETCH_SAVE persisted`). O Samsung as recarrega fora da janela do setter/spring: nenhuma decisão `setter` ou `spring` no log. O módulo só corrigia depois do primeiro quadro (`CLOCK_DEPTH_APPLIED result=MISMATCH` → nova medição), 30–200 ms depois; o relógio crescia, encolhia e o Depth trocava (`sky` → `objectCapture`, `none` → `sky`).
- Correção: `WakeGeometry.correct`, no primeiro pre-draw acordado. Se a cena tem alturas salvas já corroboradas na tela para a mesma fonte, layout e projeção, elas entram pelo setter do próprio Samsung, e esse quadro não é desenhado (`CLOCK_WAKE_GEOMETRY_CORRECTED`). Uma tentativa por cena e carga a cada 3 s. O primeiro despertar de cada cena depois de reiniciar o SystemUI ainda passa pela medição.
- Central sobre o bloqueio: `source=wallpaper` em todas as aberturas, peso 0,44–0,51 do brilho do corpo (média da foto 0,45–0,46) e `dim=0.08` do painel do Samsung.

- Ajuste R12c: a base `wallpaper` lê a foto sem o blur e o dim do painel; o peso do Brilho do corpo nas aberturas sobre o bloqueio é multiplicado por 1,15 (limite 1), o que dá lift ~0,13–0,15 em vez de 0,11–0,13. Esse valor é empírico, vem do retorno físico ("muito pouca a diferença"), não de uma medição comparativa. A central desbloqueada não muda.

## 14. Round 13: escolha automática do Depth medida com o relógio em repouso

Coleta `OULG_PR231_R12_20261207_214950` (build `8bb3ea6bd0`, que já inclui o R12c):

- As alturas estão resolvidas: todos os despertares aplicam 2,068 (`CLOCK_DEPTH_APPLIED result=MATCH`) e não houve nova medição.
- A instabilidade restante está na escolha automática. Ela é medida a cada mudança de geometria dos dígitos. No primeiro pre-draw acordado, o relógio ainda está na altura de AOD, em crescimento (`CLOCK_VISUAL_COMPOSITION bounds=[150,320][1292,806]`, 486 px de altura contra 867 px em repouso):
  - Mar/montanhas (`s9c13355f`): `none` com `landscapeHidden=0%`, ou seja, na frente das montanhas; 200–250 ms depois, `sky` com 7%.
  - Obelisco (`scd08b64e`): `sky` com `landscapeHidden=4%`, ou seja, atrás das árvores; 220 ms depois, `objectCapture` com `subjectHidden=9%`.
  - Ao fechar a central, o relógio desliza de volta e o mar escolheu `objectCapture` com 67% por 580 ms.
- A escolha decidida na cena (`DepthCommit`, por cena, modo e máscara) só é substituída por uma medição feita sobre uma geometria inalterada há 200 ms. Quadros em movimento desenham a escolha decidida, e uma reverificação é agendada quando a geometria para. Diagnóstico em `CLOCK_DEPTH_MODE`: `atRest=`, `committed=` e `reason=heldAtRest(measured=…)`.
- Limite: a cena que ainda não teve nenhuma medição em repouso depois de iniciar o SystemUI usa a medição corrente, como antes.

### 14.1 Coleta R13 (`OULG_PR231_R12_20261207_2215112`, build `3ce8dcd43a`)

- Obelisco: `atRest=true` com `subjectHidden=0% landscapeHidden=2%` no primeiro quadro acordado (`…525.478`, `…544.159`, `…554.450`), com decisão `committed=LANDSCAPE`, ou seja, atrás das árvores. Mar: `atRest=true committed=NONE` com 0% (`…548.177`), ou seja, na frente.
- Causa: o despertar começa às vezes no mesmo quadro em que o relógio parou ao dormir. A geometria não mudou desde aquele quadro, e o "repouso" contava a partir dele.
- Correção (R13b): toda mudança de fase (`CLOCK_PHASE`) encerra o repouso (`phaseEpoch`). O repouso passa a exigir 400 ms sem mudança de geometria.
- Coleta: `tools/collect-lock-clock.sh` substitui o script com tempos automáticos. Cada etapa começa e termina com Enter, e `x` + Enter marca o momento do erro. O vídeo é opcional, só numa etapa iniciada e terminada pelo usuário, com no máximo 30 s em 540p. O log fica restrito a `OULG_CLOCK`, com limite de 24 MB.
