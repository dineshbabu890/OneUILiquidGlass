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

## 12. Rodada 9: material do Keyguard retido na central bloqueada (coleta `OULG_PR231_R8_20261207_130056`)

Esta seção substitui, para a central bloqueada, as seções 1 ("a central é uma superfície, bloqueada ou não"), 10.4, 10.6 e 11.2. A central desbloqueada, o bloqueio, o despertar e os pop-ups não mudam.

### 12.1 Evidência (log e vídeo)

Geração 15, cartão `ec3f33e` (fundo cinza claro na posição final):

| t desde BAR_STATE 2 | y | Evento |
|---|---|---|
| −132…−15 ms | 1567→1323 | arraste com bar=1: `lockOptics=true lens=true` (material do bloqueio) |
| 0 ms | 1323 | `BAR_STATE 2`; `SHADE_LOCKED_ROUTE lens=false lockOptics=false`; `OPTICS tag=-1` |
| +5 ms | 1323 | `BODY_LIFT source=grid weight=0.444 lift=0.111`; `SHADE_TONE_APPLY style=native` |
| +340 ms | 390 | `MATERIAL_STYLE native→light`; `BODY_LIFT source=card weight=1.000 lift=0.250` |
| +379 ms | 390 | texto escuro (`lightText=false`) |

- **Fato (log):** o cartão saiu do perfil 1 no evento de barra, ainda na posição original. A partir dali, toda decisão Java (classe, véu, lado do texto, peso e cor do lift) leu a região para onde ele ia. A estabilização de 150 ms da rodada 8 só atrasou a troca para o fim do trajeto.
- **Fato (vídeo, `wake.mp4`, 8,9–10,5 s):** no bloqueio, vidro claro com delineado e texto branco; durante o trajeto, corpo mais escuro e texto branco; no topo, vidro leitoso com texto escuro. A sobreposição de horário do `screenrecord` (13:01:09.225, quadro 246) mostra o estado intermediário.
- **Geração 14 (fundo azul):** lift 0.128→0.167 sem troca de texto. O material também não é o do bloqueio.

### 12.2 Por que não existe decisão de origem a reter

O material do bloqueio não tem decisão dependente da região:

| Componente | Responsável | Depende do fundo? |
|---|---|---|
| Blur, refração, `kclift` 0.350 (`c → 1 − (1 − c)^1.35` por pixel) | SurfaceFlinger, perfil 1 | Só como entrada da função óptica, por pixel; nenhuma escolha |
| Borda | Programa pré-multiplicado, superfície KEYGUARD, ganho 1 em todo modo de cor, U = `DEFAULT_UNDER` | Não |
| Linha, preenchimento, alfa, glint (`kglinegain` 0.80, `kgdarkalpha`/`kgdarkfill`, `kgglint`) | Java, configuração `keyguard` | Não |
| Texto | SystemUI (nativo) | Não |
| Luz do corpo em Java | nenhuma (`selectBodyLift` = 0 no bloqueio) | — |

Por isso a retenção é a resolução: enquanto a central bloqueada estiver aberta, o cartão é resolvido como KEYGUARD. O conteúdo do fundo continua acompanhando a geometria, porque o compositor o lê por pixel. Nada é decidido de novo durante o deslocamento, a estabilização, a rolagem ou a mudança de geometria. Isso é o mesmo que reaplicar a curva compilada, e não uma nova curva que a imite.

### 12.3 Implementação

- **`KeyguardMaterialHold`:**
  - `holds()` vale na barra 2, inclusive para heads-up (no bloqueio ocioso eles também usam esse material), e durante a transferência após o desbloqueio;
  - `materialBar()` devolve KEYGUARD enquanto o cartão está retido.
- **Pontos de resolução** (todos passam por `State.materialBar()`):
  - `refreshLens`: `keyguardOptics`, `lens`, perfil 1 e `compositorOwnsEdge`;
  - `backdropSurface`: configuração `keyguard`, linha, preenchimento, glint e corpo;
  - `applySurfaceRoute`, `applyP3Mode` e `applyHdrEdge`: sem programa HDR, como no bloqueio;
  - a compatibilidade P3 do `cardCreate`, o `drawablePath` e o `sharedBackdrop`, que fica sempre falso;
  - `tone()`: ramo nativo do bloqueio.
- **Fim da medição na central bloqueada:**
  - `LockedShadeTone.adaptiveBar` vale só para a barra 0;
  - a abertura bloqueada não adota o grid do papel de parede nem faz captura, paleta, cabeçalho ou QS;
  - o tom adaptativo bloqueado das rodadas 5–8 foi removido.
- **Sessão:**
  - é vinculada à abertura (`shadeOpens`) e à cena do papel de parede (`ClockHooks.lockSceneToken`);
  - a origem de cada cartão é registrada pela chave da notificação: posição de repouso no bloqueio (`keyguardRestY`, dois quadros iguais) e se ele estava no bloqueio ou só apareceu após a expansão (`fromKeyguard=false`);
  - um drawable recriado dentro da sessão encontra a mesma origem (`KG_MATERIAL_HOLD phase=retained` ou `glassCreated retained=true`) e é resolvido como KEYGUARD desde o primeiro quadro;
  - nos logs a chave aparece só como hash.
- **Notificações que só aparecem após a expansão:** recebem a mesma resolução. O material do bloqueio é o mesmo para todos os cartões de uma cena, então a referência coerente é a própria resolução KEYGUARD.
- **Transferência ao desbloquear (barra 2 → 0 com a central aberta):**
  - a sessão entra em `handover`, e os cartões continuam no perfil 1;
  - a abertura desbloqueada começa (`Restart.UNLOCKED`) e segue o caminho aprovado: grid compartilhado, pré-abertura, paleta mantida ou captura;
  - quando esse material existe para a abertura (`unlockedReady`), `endKeyguardHold` re-resolve todos os cartões na mesma passada. A tag sai e a rota Java entra no mesmo quadro de cada cartão;
  - a luz do corpo Java entra sem rampa (`keyguardHoldReleasedAt`, mesma regra de `BODY_OPENING_MS`), então não há quadro sem luz nem com as duas;
  - limite: `HANDOVER_MAX_MS` = 1200 ms, depois do qual a transferência termina mesmo sem material resolvido (`reason=handoverTimeout`).
- **`lockedshadetone`:**
  - 1 (padrão) mantém o material do bloqueio;
  - 0 restaura a central bloqueada nativa, como antes;
  - título: "Material do bloqueio na central bloqueada".

### 12.4 Matriz após a rodada 9 (substitui a linha da central bloqueada da seção 9)

| | sRGB | P3 SDR | HDR |
|---|---|---|---|
| Central bloqueada (bar 2) | KEYGUARD · premultiplied · OVER, perfil 1 | idem | idem (sem programa HDR, como o bloqueio) |

`KeyguardMaterialHoldTest.aHeldCardResolvesExactlyAsTheLockScreenInEveryChroma` fixa a igualdade com o bloqueio em sRGB, P3 SDR e HDR (razões 1; 1,6; 3), com e sem heads-up, para todas as flags de linha.

### 12.5 Limites declarados

- **Tema claro:** o texto é o nativo do SystemUI nos dois estados. Esta coleta, em tema escuro, mostra texto branco no bloqueio e na central bloqueada nativa. Não há evidência para o tema claro. Se o SystemUI trocar a cor do texto na barra 2, a retenção não a força.
- **Fundo:** na central bloqueada, o fundo atrás do cartão inclui o blur do painel (`PANEL_BLUR_POLICY` raio ~50). O perfil 1 responde a esse fundo com a mesma função. Portanto, o corpo pode ficar mais uniforme que no bloqueio, por conteúdo e não por material.
- **Transferência:** o quadro exato em que o compositor aplica a região sem tag não é observável no Java. A simultaneidade foi provada só para as decisões Java.

### 12.6 Coleta para validação física

1. `debug.oulg.trace=1`. Abrir a central bloqueada sobre fundo claro (caso da g15) e sobre fundo azul (g14), com 1 e com 3 ou mais notificações, rolar e fechar.
2. Desbloquear com a central aberta.
3. Repetir em P3 SDR e com conteúdo HDR ativo.
4. Por abertura, devem aparecer:
   - `KG_MATERIAL_HOLD phase=begin` e uma linha `origin`/`expandedCard` por cartão;
   - `SHADE_LOCKED_ROUTE ... lens=true lockOptics=true hold=true`;
   - `MATERIAL_ROUTE ... surface=KEYGUARD keyguardHold=true`;
   - nenhuma `BODY_LIFT`/`SHADE_TONE_APPLY` com bar=2;
   - no desbloqueio, `phase=handover` e depois `phase=end reason=handover:grid:*`.
5. `BODY_PRESENTED ... hold=true` mede a resposta do perfil 1 sobre o fundo da central (apresentado − fonte).

## 13. Rodada 10: continuidade óptica real (coleta `OULG_PR231_R9_20261207_150154`)

### 13.1 Código carregado ≠ APK instalado

Na R9, o SystemUI continuou executando o código da R8 com o APK `0.1.133-pr231+gbd16c67c15` instalado e com SHA-256 conferido. Isso persistiu após reinícios do processo e após desativar/ativar o módulo, até a renovação do ambiente. O LSPosed (lspd) serve o dex do módulo a partir de memória (`PreLoadedApk`, indexado pelo caminho do APK). Se o refresh de `PACKAGE_REPLACED` não ocorre, o processo novo recebe o dex antigo. Reiniciar o SystemUI não resolve: o cache está no daemon, não no processo. Esta é a causa mais provável, mas ainda não provada. A rodada torna a causa observável:

- O build grava `oulg/build-info.txt` no APK com commit, versionName, versionCode e um **nonce UUID por build**.
- `MODULE_LOADED` (no `handleLoadPackage`) registra a identidade servida pelo próprio classloader e o `modulePath` recebido em `initZygote`, que é o caminho que o LSPosed carregou.
- `MODULE_IDENTITY` (assim que há `Application`) lê o mesmo recurso do APK instalado (`sourceDir` do PackageManager) e compara os nonces:
  - `match=true`, verdict `MATCH`: o código em execução é o instalado;
  - `STALE_CODE`: dex antigo em memória;
  - `path=different`: o LSPosed carregou outro caminho (cache por caminho), com `apkSha256` do instalado.
- A conferência não depende do visual nem do versionName, que é igual em rebuilds do mesmo commit.

### 13.2 Causa da rejeição física da R9

No vídeo da R9, o quadro f56 (15:01:59.261) ainda tem o material e o f57 (59.269) já o perdeu. `PANEL_BLUR` foi a 9 em 59.192 e a 51 em 59.249. `BAR_STATE 2` só ocorre em 59.296. Portanto, a perda **precede** a barra 2 e coincide com o primeiro quadro de blur do painel. Os scrims estavam `shown=false`.

O blur do painel da Samsung (`SemBlurInfo`, `BLUR_MODE_WINDOW`, aplicado ao `NotificationShadeWindowView`) cobre as regiões de blur dos cartões na mesma janela. O perfil 1 foi **solicitado** (`KG_MATERIAL_HOLD=10`, tag e perfil corretos), mas a região resultante fica sob o blur da janela: o corpo apresentado (Mar 0,449 sobre fonte 0,469) fica abaixo do que o perfil 1 produz sobre essa fonte (modelo: 0,63). A borda opaca e a luz difusa "de fora" são o blur da janela sobre o contorno. Solicitação ≠ execução.

Correção (`debug.oulg.lockedshadepanel`, padrão 1 "Na janela"): sobre o bloqueio (barras 1 e 2, e na transferência), o pedido da Samsung é interceptado. O mesmo raio vai para `SurfaceControl.Transaction.setBackgroundBlurRadius` da camada, que o RenderEngine desenha **antes** das regiões de blur da janela, e o `SemBlurInfo` é anulado.
- 0 "Samsung": devolve o caminho nativo.
- 2 "Sem blur": remove o blur do painel.
- A central desbloqueada mantém sempre o caminho nativo.
- Registro: `LOCKED_PANEL_ROUTE`.

### 13.3 A referência óptica

A R9 manteve a *função* do perfil 1. Sobre outro fundo, a mesma função produz outra aparência. A R10 mantém o *resultado* da origem:

1. **Origem:**
   - A sessão começa no próprio puxão: barra 1 com o blur do painel engatado, quando os cartões ainda estão no bloqueio. Também começa na barra 2.
   - `trackKeyguardRest` deixa de atualizar assim que o painel engata. A posição de repouso é a última antes do puxão, junto com a altura desenhada.
2. **Chave:** a chave vem de `NotificationKeys` (getKey → getEntry/getEntryLegacy/getEntryAdapter/mEntry → identidade da linha). A R9 registrava `card=none` porque `getEntry().getKey()` não responde neste firmware. O log traz `keySource`.
3. **Alvo:** o alvo é `KeyguardReference.body` (mapa de tom do perfil 1, optics 25 com o `kl` anunciado em `debug.oulg.sf.clear`, seguido do preenchimento do módulo) aplicado sobre a cor do papel de parede de bloqueio (grade do relógio, `LockWallpaperTone`) sob o retângulo de repouso. O alvo é gravado **uma vez** por cartão e por sessão.
4. **Por quadro:** o mesmo modelo é calculado no retângulo atual e `KeyguardReference.veil` dá a cor e a opacidade mínimas que levam o corpo de volta ao alvo, com teto de 0,5. O resultado é desenhado por `GlassDrawable.drawReferenceVeil`:
   - opacidade total a meio bisel do contorno, decaindo a zero no contorno, de modo que a borda e a luz de aresta do compositor ficam intactas;
   - na origem, o véu é 0: o bloqueio não muda;
   - o destino nunca vira alvo;
   - cartões que só aparecem expandidos usam a média dos alvos de origem da sessão.
5. **Log:** `KG_REFERENCE` (trace) registra origem, alvo, valor atual e degrau de opacidade, apenas quando mudam.

### 13.4 Medição

Com trace, `BODY_ZONES` mede o mesmo cartão em três momentos: `origin` (início do puxão), `moving` (+150 ms) e `settled` (+1000 ms).
- Em cada momento, mede o corpo (inset de 15 %), a faixa da borda (32 px por dentro do contorno) e o anel externo (32 px por fora).
- Cada zona é medida com a janela excluída (fonte) e como apresentada.
- O registro inclui o alvo, a predição do modelo naquela posição, o véu e a rota do painel.

`BODY_PRESENTED` continua em +700 ms.

Critérios de aprovação, no log:
- `presented.rim.p90 > presented.body.p50`: a borda continua acesa por dentro;
- `presented.outside` próximo de `source.outside`: não há luz vazando para fora do cartão;
- `presented.body.p50` estável entre `origin`, `moving` e `settled`.

### 13.5 Limites declarados

- A borda do SF reage ao fundo e não é compensada. Só o corpo é.
- O modelo usa a cor média da linha da grade, que cobre a largura inteira da tela, e não o blur exato sob o cartão.
- Raio Samsung × AOSP: assumido 1:1. A tinta de cor do blur Samsung se perde na rota de camada.
- A ordem "blur da camada antes das regiões" vale no RenderEngine AOSP. No da Samsung, só o teste físico confirma.
- O bouncer (barra 1) também passa pela rota de camada.
- O preenchimento do cartão entra no modelo como preto com a opacidade do `fillColor`. Um preenchimento claro é tratado como 0.
- Se a grade do relógio estiver ausente ou velha (> 3 min, outra cena), não há referência e o log diz `refused=grid:*`. O cartão fica no comportamento da R9 com a rota de painel corrigida.

### 13.6 Protocolo físico

1. Instalar e conferir `MODULE_IDENTITY match=true verdict=MATCH path=same`. Sem isso, a coleta não vale.
2. `debug.oulg.trace=1`. Abrir a central bloqueada sobre Mar e sobre Obelisco, com 1 e com 3 ou mais notificações, rolar e fechar. Desbloquear com a central aberta.
3. Esperar:
   - `LOCKED_PANEL_ROUTE route=layer`;
   - `KG_MATERIAL_HOLD phase=origin ... keySource=… reference=r/g/b`, com `origins>0`;
   - `KG_REFERENCE source=origin`;
   - `BODY_ZONES` com os três momentos;
   - no fim, `LOCKED_PANEL_ROUTE change=native`.
4. Testes: `KeyguardReferenceTest` (fundos escuro, claro e colorido; ΔL sem e com compensação; transparência preservada em 1−a), `PresentedZonesTest` (luz interna × externa, borda opaca), `NotificationKeysTest`, `ModuleIdentityTest`, `LockedPanelRouteTest`, `KeyguardMaterialHoldTest.theSessionReferenceComesFromOriginsOnly`.
