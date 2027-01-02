# OneUILiquidGlass — catálogo de controles em 26/10/2026

**Fonte:** `app/src/main/java/io/github/igorcv88/oneuiliquidglass/glass/Tuning.java`, `sfhook/oulg_sf.c`, `sfhook/refract.h`, `sfhook/module/service.sh` no commit-base `11e1f3e6f2220c1eb6c7831cdf61279a981dcc03`. Inventário para a refatoração da interface, não captura do estado efetivo do aparelho.

**Atualização de integração (main após #57):** `lensregiondiff`/gate `region` foram removidos; `popuplock` e `orphandraw` foram adicionados. O inventário ativo agora tem 103 propriedades. O interruptor `sfrefract` pertence ao helper live e não pode ser persistido pela ponte do APK.

**Abrangência atual (29/10):** **152 chaves distintas** no catálogo gerador, incluindo controles separados de opacidade e iluminação das cápsulas QS e os seis controles ópticos por região do pop-up/bloqueio; `SettingsRegistry` e a matriz são gerados e testados contra essa fonte. O módulo também tem um controle global `glass/enabled` nas SharedPreferences, fora de `debug.oulg.*`. As configurações independentes de perfil, as condições de ativação, os comandos de teste e as ações de recuperação também devem aparecer no APK.

**Exceção para `qs.*`:** são chaves do snapshot do aplicativo, sem leitura de `setprop`.

Prefixo omitido nas tabelas (demais chaves): cada entrada abaixo significa `debug.oulg.<chave>`. **L:** `Tuning` atualiza aproximadamente a cada 1 s dentro de SystemUI, mas algumas mudanças exigem recriação de material/invalidação de View. **C:** SurfaceFlinger lê ao compilar shader; mudar `setprop` não recompila o shader existente. **R:** leitura de estado; não oferecer escrita normal. Padrões são do código, não do telefone, do serviço de boot nem dos overrides do usuário.

## Modos, captura e refração amostrada — Java (L)

| Chave | Padrão | Tipo/domínio do parser | Controle / consequência |
| --- | --- | --- | --- |
| `backdrop` | `auto` | enum `auto/hybrid/capture/grid/off` | Origem do fundo; `grid` diagnóstico, `capture` pode atrasar atrás do movimento |
| `profile` | `lens` | enum `lens/snell` | Modelo de refração AGSL no caminho amostrado |
| `lens` | 0.24 | 0–0.45 | Deslocamento de borda do modelo `lens`, fração do bisel |
| `refract` | 1 | 0–6 | Multiplicador do deslocamento Snell |
| `rimhz` | 80 | inteiro 1–120 Hz | Frequência da captura da faixa de borda no pop-up |
| `rimblur` | 24 | 0–32 px | Gaussian blur da faixa capturada |
| `ior` | 1.5 | 1–2.4 | Índice óptico do Snell |
| `blur` | 8 | 0–32 px | Blur RenderEffect sobre captura; zero mantém amostra nítida |
| `sat` | 1.2 | 0–2.5 | Saturação do backdrop capturado |
| `disp` | 0.10 | 0–0.5 | Diferença relativa de deslocamento RGB |
| `hz` | 15 | inteiro 1–120 Hz | Captura geral de pop-up, quando caminho capturado ativo |
| `hzkg` | 5 | inteiro 1–120 Hz | Captura na lockscreen, quando necessária |
| `tint` | -1 | inteiro -1–255 | Alpha do véu; -1 usa GlassSpec |
| `livelens` | 1 | booleano | Faixa de refração capturada em pop-up APK-only, quando imóvel |
| `lensmaxage` | 40 | inteiro 8–500 ms | Idade máxima do quadro usado na lente capturada |
| `lenssettle` | 100 | inteiro 0–3000 ms | Tempo de espera após toque/gesto |
| `lenstransition` | 350 | inteiro 0–1500 ms | Janela extra após gesto que pode iniciar uma transição |
| `lensgate` | `directional` | enum `directional/conservative` | Corte por gesto; antigo `region` foi removido e cai no direcional |

Dependências: `liveblur=1` só ativa `live` se `sfrefract=0` e `backdrop=auto`. `livelens` só é relevante nesse caminho. `profile/lens/refract/ior/disp` podem ficar sem efeito no modo compositor; mostrar estado **inativo por dependência**, jamais fingir aplicação.

## Backdrop, blur e óptica APK — Java (L)

| Chave | Padrão | Tipo/domínio do parser | Controle / consequência |
| --- | --- | --- | --- |
| `sfrefract` | 0 | booleano | Solicita lente do compositor; serviço KernelSU pode aplicar 1 no boot |
| `liveblur` | 1 | booleano | Material live APK-only quando compositor desligado |
| `liveradius` | 80 | inteiro 0–400 px | Blur APK de pop-up e lockscreen |
| `liveshaderadius` | 60 | inteiro 0–400 px | Blur APK de cartões do shade |
| `liveoptics` | 1 | 0–2 | Ganho geral da iluminação/óptica de borda APK-only |
| `livesheen` | 0.02 | 0–0.15 | Brilho superior suave |
| `liveglint` | 0.10 | 0–1 | Reflexo curto na quina do pop-up |
| `shadeglint` | 0.22 | 0–1 | Reflexo curto da central |
| `semradius` | 0 | inteiro -1–400 px | Blur Samsung geral; -1 delega ao spec (atualmente 180 px) |
| `semradiuslens` | 14 | inteiro -1–400 px | Blur de cards marcados para lente; -1 segue `semradius` |
| `sflens` | 0.55 | 0.1–1.2 | Intensidade da lente compositor, perfil de pop-up |
| `semcurve` | `auto` | texto controlado | Curva de cor Samsung (`auto`, `spatial`, `dim`, `ultra`, `none` ou curva explícita validada); caminhos podem falhar por firmware |
| `semalpha` | 0 | inteiro -1–255 | Véu do blur Samsung; -1 segue o spec |
| `semshape` | `auto` | enum `auto/single/path/four/none` | Geometria da região Samsung |
| `shadeblur` | 1 | booleano | Blur próprio em cada card expandido |
| `kgblurpath` | 1 | inteiro 0/1 | Lockscreen: blur desenhado no drawable vs instalado na View |
| `shadeblurpath` | 1 | inteiro 0/1 | Shade: blur no drawable vs instalado na View |
| `hublurpath` | 0 | inteiro 0/1 | Pop-up com lente: blur no drawable vs instalado na View (Samsung) |
| `shadefadecut` | 0.5 | 0–1 | Limite para remover a região de blur ao desaparecer |
| `hufadecut` | -1 | -1–1 | Pop-up: limite da região de blur ao aparecer/sumir; −1 segue shadefadecut |
| `kgwinblur` | 0 | booleano | Permite rampas do blur da janela no keyguard ocioso |
| `kgblurradius` | 12 | inteiro -1–400 px | Override do blur da lockscreen; -1 segue `semradiuslens` |
| `pillglass` | 1 | booleano | Vidro na pill de overflow da lockscreen |
| `pillblur` | 40 | inteiro 0–400 px | Blur do overflow, sem marca de lente |
| `kgoptics` | 1 | inteiro 0/1 | Perfil compositor 1 na lockscreen vs perfil 0 |
| `huoptics` | 0 | inteiro 0/1 | Prévia do perfil compositor de lockscreen no pop-up |
| `kglens` | 0.40 | -1 ou 0.1–1.2 | Lente do perfil 1; -1 acompanha `sflens` |

O interruptor `sfrefract` **não comprova** que o binário nativo foi carregado: cruzar com `sf.optics`, log, módulo instalado e shader observado. `kgoptics/huoptics` funcionam por marca de raio nos cards elegíveis, não alteram automaticamente a shade.

## Cor, legibilidade, superfície e layout — Java (L)

| Chave | Padrão | Tipo/domínio do parser | Controle / consequência |
| --- | --- | --- | --- |
| `shadetone` | 3 | enum inteiro 0/1/2/3 | 0 sem proteção; 1 perfil SF tone-map; 2 véu fixo; 3 análise adaptativa via captura |
| `shadecap` | 0.55 | 0.2–1 | Teto de luminância média para texto claro no shade adaptativo |
| `shadelift` | 0.45 | 0–0.8 | Piso de luminância para texto escuro no shade adaptativo |
| `veilmax` | 0.25 | 0–0.75 | Alpha máximo do véu de contraste |
| `shadeveilshare` | 0.50 | 0.5–0.9 | Central desbloqueada: parte da área da pilha que o véu comum deixa legível (R5j; 0.50 = trecho típico, placas atrás do texto no resto; 0.80 = R5i); ao vivo |
| `stylelo` | 0.48 | 0.2–1, limitado por `stylehi` | Threshold inferior de estilo claro/escuro |
| `stylehi` | 0.62 | 0.3–1 | Threshold superior com histerese |
| `lightglass` | 0.75 | 0–0.95 | Alpha do vidro claro em pop-up/lockscreen |
| `lighttone` | `ffffff` | RGB hexadecimal de seis dígitos | Cor-base do vidro claro |
| `shadelightglass` | 0.18 | 0–0.95 | Alpha separado dos cards claros no shade |
| `shadedarkglass` | 0.14 | 0–0.95 | Opacidade independente dos cartões escuros da central; o padrão mantém os dois alphas anteriores |
| `lightoutline` | 0.8 | 0–2 | Força do contorno claro |
| `lightedge` | 1 | 0–4 | Sombra de espessura da borda clara |
| `livedarkalpha` | 20 | inteiro 0–255 | Alpha branco da região do pop-up escuro |
| `livedarkfill` | 0 | inteiro 0–255 | Alpha preto do preenchimento do pop-up escuro |
| `liverim` | 2 | 0–4 | Ganho isolado do contorno externo do pop-up |
| `popuplinegain` | 1.30 | 0.5–1.5 | Pop-up: ganho adicional só da luz da linha externa Java, sem mudar espessura, reflexos ou Now Bar |
| `popuplinebase` | 0 | 0–0.40 | Pop-up: brilho basal da linha externa Java, uniforme em todo o perímetro e independente da direção da luz e do fundo |
| `kgdarkalpha` | 20 | inteiro 0–255 | Alpha branco da região escura da lockscreen |
| `kgdarkfill` | 5 | inteiro 0–255 | Alpha preto interno da lockscreen |
| `kgrim` | 2 | 0–4 | Contorno externo da lockscreen (APK) |
| `kglinegain` | 0.80 | 0.5–1.5 | Notificações do bloqueio: luz da linha Java, independente da linha nativa do SurfaceFlinger e da Now Bar |
| `kglinebase` | 0 | 0–0.40 | Notificações do bloqueio: brilho basal da linha externa Java, uniforme e independente da direção da luz |
| `kgglint` | 0.10 | 0–1 | Reflexo interno da lockscreen |
| `shadelinegain` | 1.30 | 0.5–1.5 | Central de notificações: ganho exclusivo da luz da linha externa Java, sem mudar seu preenchimento |
| `shadelinebase` | 0 | 0–0.40 | Central de notificações: brilho basal da linha externa Java, uniforme e independente da direção da luz |
| `shadediffuse` | 0.10 | 0–0.30 | Central de notificações sem lente na central: difusão da luz da borda Java para dentro do vidro, mais forte no lado iluminado |
| `shadediffreach` | 48 | 4–48 px | Central de notificações sem lente na central: alcance (px) da difusão da borda Java |
| `shadebodylift` | 0.25 | 0–2 | Central de notificações (sobre o bloqueio com a lente ativa, vale o clareamento do bloqueio): brilho do corpo, máximo da curva do sf.kclift sobre o corpo medido do cartão, adaptativo à luminância local do fundo (média e p90 da faixa do cartão), sem alterar a opacidade |
| `textswap` | 1 | booleano | Troca cor do texto em material claro/escuro oposto ao tema |
| `headertone` | 1 | booleano | Ajusta relógio/data/operadora/ícones de status da central ao fundo |
| `icontone` | 1 | booleano | Ajusta ícone monocromático da notificação ao texto |
| `iconmode` | 1 | inteiro 0–3 | 0 desliga, 1 trata sistema e serviços, 2 também aplicativos com ícone original verificado, 3 força todos os ícones de aplicativo elegíveis |
| `iconcardsize` | 0.76 | 0.40–1 | Tamanho do desenho dentro do slot das notificações (pop-up, bloqueio e central) |
| `statusiconsize` | 0.88 | 0.55–1 | Tamanho do desenho somente dos ícones tratados na barra de status; não altera ícones preservados nem a largura do slot |
| `statusmaxicons` | 0 | inteiro 0–10 | Limite dos ícones na barra de status; 0 segue a Samsung; One UI 9 usa `NotificationIconContainer.shouldForceOverflow` e `NotificationIconContainerStatusBarViewModel.maxIcons`; reinício de SystemUI pode ser necessário após alterar |
| `iconinkmode` | 0 | inteiro 0–2 | 0 adaptativo atual, 1 cor fixa, 2 paleta personalizada conforme fundo das notificações |
| `iconfixedink` | `ffffff` | RGB hexadecimal de seis dígitos | Cor fixa dos glifos das notificações |
| `iconlightink` | `000000` | RGB hexadecimal de seis dígitos | Glifo no fundo claro das notificações |
| `icondarkink` | `ffffff` | RGB hexadecimal de seis dígitos | Glifo no fundo escuro/colorido das notificações |
| `statusinkmode` | 0 | inteiro 0–2 | 0 adaptação nativa da Samsung, 1 cor fixa, 2 paleta personalizada para status bar |
| `statusfixedink` | `ffffff` | RGB hexadecimal de seis dígitos | Cor fixa dos indicadores da barra superior |
| `statuslightink` | `000000` | RGB hexadecimal de seis dígitos | Cor dos indicadores sobre fundo claro |
| `statusdarkink` | `ffffff` | RGB hexadecimal de seis dígitos | Cor dos indicadores sobre fundo escuro/colorido |
| `popuplock` | 1 | booleano | Estabiliza o contraste do pop-up: só muda com mudança real do fundo, confirmada por uma segunda leitura |
| `orphandraw` | 1 | booleano | Aplica o tom das linhas minimizadas já no primeiro desenho da central |
| `popuptone` | 1 | booleano | Véu medido do backdrop do pop-up APK-only |
| `shadescaleveil` | 115 | inteiro 0–255 | Véu de fallback quando shade card é escalado |
| `shadelocal` | 0 | booleano | Mede a faixa de cada card no lugar do fundo inteiro |
| `lockedshadetone` | 1 | booleano | Central sobre o bloqueio: os cartões usam o mesmo tom medido da central desbloqueada, a partir do próprio fundo (0 restaura o material nativo) |
| `paneldim` | 0 | 0–0.4 | Escurecimento fixo mínimo do fundo da central; acima dele, `ShadeNeedDim` acrescenta só o que falta quando a troca da tinta não resolve |
| `shadehdr` | 1 | 0/1 | R5: com HDR na tela, o modelo de contraste da central considera o escurecimento SDR (1/hdrSdrRatio); ao vivo |
| `paneldimramp` | 240 | inteiro 0–600 ms | R5: entrada do escurecimento do painel após a decisão (smoothstep); 0 = degrau anterior; ao vivo |
| `panelblurcap` | 70 | inteiro -1–400 px | Limite do raio de desfoque do fundo da central; -1 mantém o raio nativo da Samsung |
| `panelnativegray` | 0 | booleano | Preserva o ajuste cinza nativo da Samsung no painel quando ligado; desligado por padrão |
| `panelcolor` | 00000000 | RGBA hexadecimal | Tinta RGBA adicional sobre o fundo da janela da central, independente das notificações |
| `headergap` | 7 | 0–8 dp | Espaço extra entre cabeçalho e título expandido; 0 nativo |
| `cardradius` | 28.5 | 0–36 dp | Raio dos cantos dos cartões de notificação (mínimo efetivo 16); 0 nativo |
| `cardminheight` | 80 | 0–120 dp | Altura mínima dos cartões de notificação, com até 3 linhas de texto no recolhido; 0 nativo |
| `mediaart` | 0.50 | 0–1 | Opacidade da capa de mídia sobre o vidro na central e no cartão de mídia das atividades ao vivo (interface: 50–100%; valores anteriores de 5–49% continuam aceitos); 0 restaura a capa nativa |

Observar que as propriedades `lightglass` e `shadelightglass` se aplicam a superfícies distintas. Não unificar os sliders. Os nomes `kgrim` (Java) e `sf.kgrim` (compositor) são **parâmetros diferentes**.

## Estado e diagnóstico — Java

| Chave | Padrão | Fase | Controle / consequência |
| --- | --- | --- | --- |
| `sf.optics` | 0 no parser; biblioteca anuncia 9 | R | Handshake da versão de óptica carregada; **indicador, não slider** |
| `perf` | 0 | L | Instrumentação de tempos de hooks, deve ter aviso de custo |
| `trace` | 0 | L | Diagnóstico detalhado de árvores/janelas; evitar coleta permanente |
| `edgepremul` | 0 | inteiro 0–4 | 0 = composição original no modo sRGB (padrão); somente a borda Java das notificações em DISPLAY_P3 recebe automaticamente o modo 3, se `debug.oulg.p3edgecompat` não for 0. Diagnóstico manual: 1 = alpha premultiplicado SRC_OVER; 2 = PLUS +0%; 3 = PLUS +50%; 4 = PLUS +40%. Configurações salvas não são substituídas. |
| `kgsharedoptics` | 1 | booleano 0–1 | Notificação KG: 1 reutiliza a óptica Java da Now Bar junto com o contorno estrutural nativo (`sf.kgfixedrim=1`); essa combinação foi aprovada visualmente no DZIF. Desligar o contorno nativo eliminou a profundidade do vidro. Corpo, refração e blur não mudam. 0 desativa apenas a óptica Java adicional. |

## Perfis do SurfaceFlinger — C

**Fase C para todas as propriedades abaixo**, inclusive `sf.debug` e `sf.norewrite`: valores congelados no código do programa compilado. Não reiniciar o compositor automaticamente ao arrastar o slider. O parser C usa `strtof` sem clamping geral; **os limites seguros abaixo devem ser estabelecidos por testes e pelo validador de entrada** antes de exposição irrestrita. O campo “padrão” foi extraído de `sfhook/refract.h`.

| Chave (`sf.*`) | Padrão | Perfil / efeito |
| --- | --- | --- |
| `sf.core` | 56 | Heads-up: raio do blur do miolo (px; 0 desliga) |
| `sf.taps` | 48 | Heads-up: amostras por pixel |
| `sf.ramp` | 1 | Heads-up: profundidade em biséis até raio pleno |
| `sf.hubloom` | 0 | Heads-up: supressão de amostras claras/bloom; 0 mantém disco simples |
| `sf.edgeblur` | 8 | Heads-up: raio do blur no contorno em px, uma curva contínua até o miolo (0 restaura v0.7) |
| `sf.hublur` | 1 | Heads-up: multiplicador do blur adicional na superfície inteira, independente do blur base |
| `sf.hubodylens` | 0.06 | Heads-up: refração difusa do miolo e da superfície contínua (0 desliga) |
| `sf.hurefract` | 1 | Heads-up: multiplicador de toda a refração (aro e miolo) |
| `sf.kgcore` | 80 | Lockscreen: raio nominal do miolo em px |
| `sf.kgtaps` | 48 | Lockscreen: amostras por pixel |
| `sf.kgramp` | 1.5 | Lockscreen: rampa do blur |
| `sf.kgsat` | 0.95 | Lockscreen: saturação |
| `sf.kgtone` | 0 | Lockscreen: curva de destaque |
| `sf.kgrim` | 0.72 | Lockscreen: reflexão do aro **no shader nativo** |
| `sf.kgspec` | 0.17 | Lockscreen: specular |
| `sf.kgflat` | 0.50 | Lockscreen: achatamento da transmissão |
| `sf.kglevel` | 0.85 | Lockscreen: luminância-alvo do achatamento |
| `sf.kgcool` | 0.50 | Lockscreen: matiz fria |
| `sf.kgtilt` | 1.42 | Lockscreen: inclinação da luz (rad) |
| `sf.kgline` | 0.62 | Lockscreen: contorno |
| `sf.kgfixedrim` | 1 | Lockscreen: 1 preserva linha, Fresnel e brilho especular estruturais (padrão); 0 remove os três somente para teste A/B, com perda confirmada de relevo visual |
| `sf.kgcorecap` | 48 | Lockscreen: teto do raio efetivo do miolo (px) |
| `sf.kggradient` | 1 | Lockscreen: transição contínua vidro-miolo (0–1; 0 usa curva anterior, junto de kgcorecap=62 restaura referência) |
| `sf.kgband` | 0.85 | Lockscreen: largura da transição óptica (fração do raio do canto; 0 restaura v0.22; abaixo de ~0.42 fica no bisel mínimo) |
| `sf.kgbodylens` | 0.05 | Lockscreen: curvatura da lente no miolo (ampliação uniforme; 0 desliga) |
| `sf.kgblurexp` | 2 | Lockscreen: expoente da subida do blur na transição (1–4; maior = menos blur na transição) |
| `sf.kgedgeblur` | 48 | Lockscreen: raio extra do blur no contorno (igual ao teto do miolo para blur uniforme, 0 restaura o contorno nítido com miolo) |
| `sf.kgblur` | 1 | Lockscreen: multiplicador do blur adicional em toda a superfície, independente do blur base |
| `sf.kgrefract` | 1 | Lockscreen: multiplicador de toda a refração (aro e miolo) |
| `sf.kgflatcap` | 0.22 | Lockscreen: teto do peso de achatamento |
| `sf.kgcoredim` | 0 | Lockscreen: redução de brilho do miolo |
| `sf.kgglow` | 0.70 | Lockscreen: largura do glow do aro |
| `sf.shadecap` | 0.55 | Perfil 2 shade: teto da luminância para texto claro |
| `sf.shadelift` | 0.45 | Perfil 2 shade: piso da luminância para texto escuro |
| `sf.hulight` | 0.40 | Heads-up: luz que entra pelo contorno conforme o fundo ali (0 restaura v0.26) |
| `sf.hudiffuse` | 0.35 | Heads-up fora do bloqueio (perfil 0): difusão da luz da borda para dentro do vidro, pela luminância do fundo na borda (0–1; padrão aprovado 0,35 desde o optics 24; 0 = optics 21) |
| `sf.hudiffreach` | 48 | Heads-up: alcance (px) da difusão da borda, limitado a 0,9 do raio do canto |
| `sf.kglight` | 0.50 | Lockscreen: luz que entra pelo contorno conforme o fundo ali (0 restaura v0.26) |
| `sf.kgdepth` | 16 | Lockscreen: alcance máximo (px) do véu fraco que entra no cartão. O brilho da borda é local, dinâmico e independente desse alcance; requer reinício do userspace. |
| `sf.kgdiffuse` | 0.18 | Lockscreen: intensidade do véu que entra no cartão, em fração da luz que entra pelo contorno (0–1; 0.18 = aprovado) |
| `sf.shadelight` | 0.30 | Perfil 2 shade: luz que entra pelo contorno conforme o fundo ali (0 restaura v0.26) |
| `sf.shadediffuse` | 0 | Perfil 2 shade: difusão da luz da borda para dentro do vidro, em fração da luz que entra (0–1; 0 = optics 21) |
| `sf.shadediffreach` | 16 | Perfil 2 shade: alcance (px) da difusão da borda, limitado a 0,9 do raio do canto |
| `sf.qslens` | 0.30 | Quick Settings: refração do fundo junto ao contorno (0 desliga a refração e o fundo refratado) |
| `sf.qsbody` | 0.35 | Quick Settings: opacidade do fundo refratado no contorno |
| `sf.qsdepth` | 18 | Quick Settings: profundidade (px) da luz vinda de um contorno branco |
| `sf.debug` | 0 | Modo de diagnóstico 0–2 e 5: 0 sem tinta; 1 magenta/ciano para programas reescritos; 2 mapa verde da luminância local na borda das notificações do bloqueio; 5 sonda de composição (alpha e programa) |
| `sf.norewrite` | 0 | 1 desativa a reescrita dos shaders ao compilar |
| `sf.huclear` | 0 | Clear Glass experimental no heads-up (inteiro 0–2): 0 desligado, GLSL idêntico ao optics 11; 1 todos os cartões do perfil; 2 por cartão, pela fatia de força da tag |
| `sf.kgclear` | 0 | Clear Glass experimental no bloqueio (inteiro 0–2): 0 desligado, GLSL idêntico ao optics 11; 1 todos os cartões do perfil; 2 por cartão, pela fatia de força da tag |
| `sf.hcband` | 0.42 | Clear Glass heads-up: largura da banda de refração (fração do raio do canto, 0.42–1) |
| `sf.hcamp` | 0.40 | Clear Glass heads-up: teto da amplitude da refração na borda (0–0.5; o compositor ainda limita por σ ≥ 0.25) |
| `sf.hcbody` | 0 | Clear Glass heads-up: domo λ0 da refração do corpo (0–0.15) |
| `sf.hcbody2` | 0 | Clear Glass heads-up: domo cúbico λ2 (0–0.05; λ0 + 3λ2 acima de 0.45 volta ao padrão) |
| `sf.hcedge` | 24 | Clear Glass heads-up: raio do blur no contorno em px (0–48; acima do miolo é reduzido ao miolo) |
| `sf.hccore` | 24 | Clear Glass heads-up: raio do blur depois da banda em px (0–48) |
| `sf.hcblurexp` | 2 | Clear Glass heads-up: expoente da subida do blur (1–4) |
| `sf.hcfold` | 2 | Clear Glass heads-up: menisco, amplitude sobre a banda (0–3; 0 mantém a laje do optics 12) |
| `sf.hcsat` | 1.05 | Clear Glass heads-up: saturação do corpo (0.9–2) |
| `sf.hcscrim` | 0 | Clear Glass heads-up: escurecimento sobre fundo preto (0–0.6) |
| `sf.hcadapt` | 1 | Clear Glass heads-up: blur adaptativo, parcela do blur largo onde sobra estrutura grande (0–1; 0 desliga) |
| `sf.kcfold` | 2 | Clear Glass lockscreen: menisco, amplitude sobre a banda (0–3; 0 mantém a laje do optics 12) |
| `sf.hclift` | 0 | Clear Glass heads-up: clareamento do corpo, 1 − (1 − c)^(1 + lift) (0–2; 0 desliga) |
| `sf.kclift` | 0 | Clear Glass lockscreen: clareamento do corpo, 1 − (1 − c)^(1 + lift) (0–2; 0 desliga) |
| `sf.hcneutral` | 0 | Clear Glass heads-up: neutralização dos quase-brancos do material (0–1; só age com o material ativo) |
| `sf.hchlneutral` | 0 | Clear Glass heads-up: neutralidade dos realces (0–1, linear; 0 = nada emitido); exige o blur adaptativo |
| `sf.hckernel` | 0 | Clear Glass heads-up: kernel do blur adaptativo (0 = discos atuais; 1–3 = Gaussiano aninhado, limiares 0,035–0,14 / 0,04–0,16 / 0,03–0,12; só age com o blur adaptativo ligado) |
| `sf.hcdisp` | 0 | Clear Glass heads-up: dispersão RGB cromática apenas na borda curva (0–0.3; 0 = nada emitido; exige reiniciar o userspace) |
| `sf.hcscrimmax` | 0 | Clear Glass heads-up: escurecimento sobre fundo branco (0–0.8; limitado a scrim + (1 − scrim)/2) |
| `sf.kcband` | 0.42 | Clear Glass bloqueio: largura da banda de refração (fração do raio do canto, 0.42–1) |
| `sf.kcamp` | 0.40 | Clear Glass bloqueio: teto da amplitude da refração na borda (0–0.5; o compositor ainda limita por σ ≥ 0.25) |
| `sf.kcbody` | 0 | Clear Glass bloqueio: domo λ0 da refração do corpo (0–0.15) |
| `sf.kcbody2` | 0 | Clear Glass bloqueio: domo cúbico λ2 (0–0.05; λ0 + 3λ2 acima de 0.45 volta ao padrão) |
| `sf.kcedge` | 24 | Clear Glass bloqueio: raio do blur no contorno em px (0–48; acima do miolo é reduzido ao miolo) |
| `sf.kccore` | 24 | Clear Glass bloqueio: raio do blur depois da banda em px (0–48) |
| `sf.kcblurexp` | 2 | Clear Glass bloqueio: expoente da subida do blur (1–4) |
| `sf.kcveil` | 0.04 | Clear Glass bloqueio: peso do véu aditivo em direção ao nível (0–0.2) |
| `sf.kclevel` | 0.85 | Clear Glass bloqueio: luminância-alvo do véu (0.1–0.85) |
| `sf.kcdim` | 0 | Clear Glass bloqueio: escurecimento multiplicativo do corpo (0–0.3) |
| `sf.kcknee` | 0 | Clear Glass bloqueio: compressão dos realces (0–0.6) |
| `sf.kcsat` | 1 | Clear Glass bloqueio: saturação do corpo (0.9–1.3) |
| `sf.kccool` | 0.50 | Clear Glass bloqueio: matiz fria, mesmo significado de `sf.kgcool` (0–2) |
| `sf.kcdisp` | 0 | Clear Glass bloqueio: dispersão RGB cromática apenas na borda curva (0–0.3; 0 = nada emitido; exige reiniciar o userspace) |
| `shaderefract` | 0 | Central desbloqueada: refração do compositor nos cartões (experimental; só com sf.clear sr:1) |
| `shaderefractradius` | 0 | Central desbloqueada refrativa: raio da região de blur em px (0–40; 0 = automático: no filtro nativo 10 sobre o blur do painel, no filtro de disco 12; 1–9 sobem para 10, abaixo de 10 o RenderEngine mistura a imagem nítida) |
| `shadecardradius` | 10 | Central desbloqueada refrativa com a supressão de estruturas compilada (sf.clear st:1): raio da região de blur de cada cartão em px (-1–60; -1 = igual ao painel; abaixo de 10 sobe para 10). O cartão desfoca de novo a imagem já desfocada do painel; ao vivo |
| `shaderefractdiag` | 0 | Central desbloqueada refrativa: modo diagnóstico reversível (cartões refrativos mostram banda, grade da textura amostrada e deslocamento; só com sf.clear o≥27 e sf.srdiag=1) |
| `sf.shaderefract` | 0 | Central desbloqueada: perfil 2 como material refrativo (0 desligado, GLSL idêntico ao optics 25; 1 ligado) |
| `sf.srband` | 1.0 | Central refrativa: largura da banda de refração (fração do raio do canto, 0.42–1) |
| `sf.sramp` | 0.45 | Central refrativa: amplitude da refração da borda (0–0.5, limitada a (0.75 − corpo)/1.5) |
| `sf.srbody` | 0.03 | Central refrativa: refração do corpo, domo paraxial (0–0.15) |
| `sf.sredge` | 24 | Central refrativa: blur adicional no contorno em px (0–64, no máximo o do miolo) |
| `sf.srcore` | 44 | Central refrativa: blur adicional depois da banda em px (0–64) |
| `sf.srdim` | 0.08 | Central refrativa: escurecimento do corpo que continua a cor do painel (0–0.3; paneldim aprovado 0.17, padrão do código 0.08) |
| `sf.srlight` | 0 | Central refrativa: luz de borda do compositor (0–2; 0 = só a iluminação do módulo) |
| `sf.srfilter` | 0 | Central refrativa: filtragem (optics 28; 0 nativa = uma leitura da textura já filtrada pelo RenderEngine; 1 = disco do optics 27, B-spline + 32 amostras; exige reiniciar o userspace) |
| `sf.srlong` | 2.0 | Central refrativa: ganho das bordas longas (optics 29; 1–2,5; deslocamento das bordas retas longas de um cartão alongado em relação ao das extremidades, contínuo nos arcos; 1 = campo do optics 28; exige reiniciar o userspace) |
| `sf.srrim` | 0.5 | Central refrativa: luz de borda a partir da cor amostrada (optics 29, só filtragem nativa; 0–1,5; 0 = nenhuma; com >0 o cartão refratado deixa de receber a difusão de borda do módulo; exige reiniciar o userspace) |
| `sf.srdisp` | 0 | Central refrativa: dispersão espectral cromática de 7 amostras (React Bits) na borda curva (só filtragem nativa; 0–0.3; 0 = nada emitido; exige reiniciar o userspace) |
| `sf.srglint` | 0 | Central refrativa: reflexo de borda sensível à cor do fundo, fórmula LiquidDroid (só filtragem nativa; 0–1.5; 0 = nada emitido; exige reiniciar o userspace) |
| `sf.srlip` | 0 | Central refrativa: contorno externo fino quadrático sensível ao fundo, fórmula React Bits (só filtragem nativa; 0–1.5; zero no preto OLED; 0 = nada emitido; exige reiniciar o userspace) |
| `sf.srgleam` | 0 | Central refrativa: brilho angular de borda de duas bandas nos cantos, fórmula React Bits (só filtragem nativa; 0–1.5; 0 = nada emitido; exige reiniciar o userspace) |
| `sf.srclear` | 0 | Central refrativa: reutiliza o mesmo menisco, blur e material Clear Glass da tela de bloqueio (oulg_clear1) nos cartões da central desbloqueada (0–1; 0 = desligado; exige reiniciar o userspace) |
| `sf.qsclear` | 0 | Central de controle: reutiliza o mesmo menisco, blur e material Clear Glass da tela de bloqueio (oulg_clear1) nas cápsulas e controles rápidos (0–1; 0 = desligado; exige reiniciar o userspace) |
| `sf.kcpool` | 0 | Clear Glass (bloqueio/central): acúmulo de luz na borda oposta à fonte + reflexo suave (fórmula Vaso; 0–1,5; 0 = nada emitido; exige reiniciar o userspace) |
| `sf.srpool` | 0 | Central refrativa: acúmulo de luz na borda oposta à fonte + reflexo suave (fórmula Vaso, só filtro nativo; 0–1,5; 0 = nada emitido; exige reiniciar o userspace) |
| `sf.kctint` | 0 | Clear Glass (bloqueio/central): borda tingida pela própria cor do vidro (fórmula Glass.control; 0–2; 0 = nada emitido; exige reiniciar o userspace) |
| `sf.kchair` | 0 | Clear Glass (bloqueio/central): contorno externo escuro fino nas laterais verticais (fórmula Glass.control; 0–1,5; 0 = nada emitido; exige reiniciar o userspace) |
| `sf.kcwrap` | 0 | Clear Glass (bloqueio/central): envolvimento suave de luz logo fora da borda (fórmula Glass.control; 0–1; 0 = nada emitido; exige reiniciar o userspace) |
| `sf.srdiag` | 0 | Central refrativa: compila a visualização diagnóstica (0 = ausente de todo programa, nenhuma tag a seleciona; 1 = presente, selecionada por shaderefractdiag; exige reiniciar o userspace) |
| `sf.srstruct` | 0 | Central refrativa: supressão de estruturas no blur do painel, que os cartões mostram já tratado (R5; 0–1; 0 = nada emitido, GLSL idêntico ao optics 29; R5e: luma em direção à média de um contexto amplo (três anéis), na mesma proporção no núcleo e nas bordas de uma estrutura; croma mantida; só com sf.shaderefract 1 e filtragem nativa; exige reiniciar o userspace) |
| `sf.srstructreach` | 96 | Central refrativa: alcance da supressão de estruturas em px de tela (R5e: anel do meio; anéis em metade, 1 e 2 vezes; 16–96; exige reiniciar o userspace) |
| `sf.srstructlo` | 0.08 | Central refrativa: contraste relativo do pixel com o contexto a partir do qual a supressão é plena (R5e; 0,02–0,3; exige reiniciar o userspace) |
| `sf.srstructtaps` | 8 | Central refrativa: leituras extras por pixel da supressão de estruturas (R5e; 4, 6, 8 ou 12; padrão 8, aprovado na R5e; exige reiniciar o userspace) |
| `sf.srstructdiag` | 0 | Central refrativa: diagnóstico compilado da supressão de estruturas (R5; 1 = vermelho peso, azul painel identificado; exige reiniciar o userspace) |
| `shadestructpanel` | 1 | Central desbloqueada: a supressão de estruturas também no blur do painel, com o Quick Settings recolhido (R5; ao vivo; só com sf.clear st:1; 0 = a supressão não atua) |
| `shadesample` | 250 | inteiro 100–900 ms | Central desbloqueada aberta: intervalo entre leituras do fundo enquanto nada está pendente (detecção). Não altera as confirmações (300/900/1800 ms); 900 = cadência do #233. Experimento da rodada R2 |
| `shadebodyneutralgain` | 1 | 0–2 | Central desbloqueada: ganho do brilho do corpo sobre fundo neutro (preto, cinza, branco), multiplicando o clareamento do corpo; 1 = aparência R2 idêntica. Rodada R3 |
| `shadebodychromagain` | 1 | 0–2 | Central desbloqueada: ganho do brilho do corpo sobre fundo colorido (croma relativa contínua da cor amostrada); 1 = aparência R2 idêntica. Rodada R3 |
| `shadeedgeneutralgain` | 1 | 0–2 | Central desbloqueada: ganho do contorno Java (linha externa, brilho basal, difusão, contorno escuro sobre corpo claro) sobre fundo neutro; não altera a luz de borda do compositor (sf.srrim); 1 = aparência R2 idêntica. Rodada R3 |
| `shadeedgechromagain` | 1 | 0–2 | Central desbloqueada: ganho do contorno Java sobre fundo colorido; não altera a luz de borda do compositor (sf.srrim); 1 = aparência R2 idêntica. Rodada R3 |
| `shadeinkprefer` | 1 | booleano | Central desbloqueada: depois de uma revisão, um material no limite da legibilidade (margem abaixo de 0,03) dá lugar à outra tinta quando ela é legível com margem de pelo menos 0,03 e 0,06 maior, confirmada em 900 ms; a escolha da abertura nunca é trocada assim (0 = histerese da R2). Rodada R3 |
| `shaderegionfade` | 1 | booleano | Central desbloqueada: a região de um cartão refrativo acompanha a opacidade mostrada do cartão em vez do corte de shadefadecut, e um cartão admitido mantém a região enquanto o blur do painel recua do repouso, na fração do blur que resta (0 = corte e queda em um quadro, como antes). Regiões não refrativas mantêm o corte. Rodada R4 |
| `shadelightadapt` | 1 | booleano | Central desbloqueada: uma revisão do material durante a sessão recalcula o peso do brilho do corpo pela própria amostra (0 = mantém o peso da abertura, comportamento do #233) |
| `hupolicy` | 0 | booleano | Pop-up: depois da aquisição, o contraste só muda quando a tinta em uso fica ilegível, com a política perceptual da central (confirmação proporcional, histerese, alívio); 0 = portão de lados anterior |
| `sf.clear` | ausente = desconhecido | R, marcador `hu:<modo>,kg:<modo>` dos modos do último programa compilado; **indicador, não slider**; ausência não confirma nem nega ativação |
| `sf.optics` | 9 anunciado pela lib | R, handshake; já listado em Java |

## Recursos sem prop correspondente

| Recurso | Localização hoje | Na futura interface |
| --- | --- | --- |
| Ligar/desligar o efeito global | `Config.KEY_ENABLED` em SharedPreferences | Interruptor principal com estado real e aviso de restart |
| Criar notificação teste | `MainActivity`, channel high, BigText em 5 s, sem ações | Botão fixo em Testes; BigText real, ícone do app, botões funcionais e opcional HUN |
| Ativar/desativar módulo KernelSU | KernelSU e service.sh | Estado detectado, instruções e ação de recuperação; não forçar instalação pelo APK |
| Checar shader carregado | `OULG_SF`, `sf.optics`, dump de shaders | Diagnóstico legível: carregado / reescrita observada / falhou / incerto |
| Reiniciar SystemUI | CLI | Ação explícita, confirmação e instrução de recuperação; sem automação no arranque |
| Recompilar shaders/reiniciar SF | CLI/boot + cache | Ação avançada separada, confirmada, com pré-requisitos e watchdog; nunca pelo movimento do slider |
| Exportar/importar preset | Inexistente | JSON versionado com diff, validação, backup e rollback |
| Exibir preview aproximada | Inexistente | Mock não privilegiado, reativo ao controle; rótulo de simulação |

## Auditoria obrigatória no Work

1. Gerar o registry diretamente dos pontos de leitura **e confrontar** com esta lista após qualquer mudança no código. Falha de cobertura no CI se nova prop não tiver especificação.
2. Preservar distinção entre padrão, override em `getprop`, valor desejado no APK, valor aplicado em SystemUI e valor ainda pendente de recompilação em SF.
3. Não transformar `sf.optics` em opção de usuário; não confundir `kgoptics` (seleção de perfil) com confirmação do compositor.
4. `debug.*` expira no reboot: persistência deve ser uma política explícita, com caminho de rollback, e não presumida.
5. Validar o comportamento de cada toggle nos três estados (heads-up, keyguard, shade) e nos dois temas; dependências devem desabilitar controles contextualmente, sem perder valor salvo.


## Central de controle — pós-PR #75

Controles `qs.*` são lidos pelo snapshot `QsStyle` em callbacks de configuração e aplicam ao vivo. Cápsulas são vidro transparente sobre fundos escuros/coloridos e recebem um tom escuro discreto (`qs.lightfill`/`qs.lightcolor`, teto 18%) sobre apps claros; agora podem adicionar um filme claro independente (`qs.lightglassopacity`/`qs.lightglasscolor`, padrão desativado). A luz da lente no fundo claro tem ganho separado `qs.lightoptics`, sem mudar o contorno basal ou as cenas coloridas. Discos QuickTile ligados/desligados possuem paletas próprias por cena, com ícones monocromáticos associados ao mesmo modelo. O padrão remove o fundo dos discos desligados identificados; em fundo escuro/colorido, os outros discos mantêm a cor Samsung até ativar a paleta opcional. O Theme Park pode alterar o preenchimento nativo, portanto a identificação dos discos pequenos requer validação. `qs.darkfill`, `qs.darkcolor`, `qs.idle`, `qs.active`, `qs.track` e `qs.lightstyle` são legado, preservados apenas para importar/exportar perfis, e não têm efeito.

| Chave | Padrão | Tipo/domínio do parser | Controle / consequência |
| --- | --- | --- | --- |
| `qs.darkfill` | 0 | 0–0.18 | Legado sem efeito visual; o interior das cápsulas é sempre transparente |
| `qs.lightfill` | 0 | 0–0.18 | Tom escuro das cápsulas sobre apps claros (transparentes sobre fundos escuros/coloridos) |
| `qs.darkcolor` | ffffff | RGB hexadecimal | Legado sem efeito visual; o interior das cápsulas é sempre transparente |
| `qs.lightcolor` | ffffffff | RGB hexadecimal | Cor do tom das cápsulas sobre apps claros |
| `qs.lightglassopacity` | 0 | 0–1 | Opacidade extra do interior das cápsulas sobre fundo claro; zero preserva o material atual |
| `qs.lightglasscolor` | ffffff | RGBA hexadecimal | Cor do filme claro de opacidade das cápsulas |
| `qs.lightoptics` | 0.36 | 0–2 | Intensidade óptica do contorno sobre fundo claro, separada da linha basal e da cena colorida |
| `qs.glint` | 0 | 0–1 | Reflexo especular adicional no canto superior esquerdo das cápsulas; zero elimina brilho duplicado |
| `qs.sliderlightcolor` | 000c2189 | RGBA hexadecimal | Preenchimento RGBA de brilho e volume sobre fundo claro |
| `qs.sliderdarkcolor` | f1f7ffe0 | RGBA hexadecimal | Preenchimento RGBA de brilho e volume sobre fundo escuro ou colorido |
| `qs.tilelight` | 1 | booleano | Habilita contraste de discos e ícones sobre fundo claro sem alterar as cápsulas |
| `qs.hideoffdiscs` | 1 | booleano | Ocultar fundo e aro dos discos desligados, sem ocultar ícones; aplica em cenas claras e coloridas apenas a tiles identificados |
| `qs.tilelighton` | 000c21cd | RGB hexadecimal | Disco ligado sobre fundo claro |
| `qs.tilelightoff` | 24324666 | RGB hexadecimal | Disco desligado sobre fundo claro |
| `qs.tilelightoffalpha` | .24 | 0–1 | Opacidade do disco desligado sobre fundo claro |
| `qs.tilelightonink` | ffffffeb | RGB hexadecimal | Ícone monocromático ligado sobre fundo claro |
| `qs.tilelightoffink` | 000c21cd | RGB hexadecimal | Ícone monocromático desligado sobre fundo claro |
| `qs.tiledark` | 1 | booleano | Habilita paleta personalizada para fundo escuro/colorido (ligado por padrão) |
| `qs.tiledarkon` | ffffffd9 | RGB hexadecimal | Disco ligado sobre fundo escuro/colorido |
| `qs.tiledarkoff` | e6f0ff40 | RGB hexadecimal | Disco desligado sobre fundo escuro/colorido |
| `qs.tiledarkoffalpha` | .10 | 0–1 | Opacidade do disco desligado sobre fundo escuro/colorido |
| `qs.tiledarkonink` | 17202ff2 | RGB hexadecimal | Ícone monocromático ligado sobre fundo escuro/colorido |
| `qs.tiledarkoffink` | ffffffe6 | RGB hexadecimal | Ícone monocromático desligado sobre fundo escuro/colorido |
| `qs.idle` | 0 | 0–0.12 | Legado sem efeito visual; discos desligados são sempre transparentes |
| `qs.active` | .90 | 0–1 | Legado sem efeito visual; os círculos mantêm as cores da Samsung |
| `qs.darkrim` | 0.28 | 0–1 | Intensidade do contorno sobre fundos escuros ou coloridos |
| `qs.lightrim` | .18 | 0–1 | Intensidade do contorno de luz sobre apps claros |
| `qs.edgeblur` | 12 | inteiro 12–32 px | Desfoque do fundo lido pela lente dinâmica no contorno das cápsulas |
| `qs.outer` | 1 | 0.50–1 | Espessura da pílula inteira dos sliders (o toque continua na área da Samsung) |
| `qs.track` | .88 | 0.10–1 | Legado sem efeito visual; preservado para importar e exportar perfis |
| `qs.fill` | .85 | 0.10–1 | Espessura do preenchimento branco dentro da cápsula; a mesma margem vale nas pontas |
| `qs.lightstyle` | light | enum obsidian/light | Legado sem efeito visual; ambos usam vidro translúcido e tinta adaptativa |
| `sf.qslight` | 0.90 | Quick Settings: ganho da iluminação do compositor na borda (0–2); padrão 0.90 em Frosted e Clear, aplicado após recompilação. |

## Energia — R6

Política voluntária de energia lida pelo `EnergyGovernor` no SystemUI. Padrão: nenhuma redução automática; o vidro só é suspenso por escolha do usuário (docs/OULG_UI_PLAN/ENERGY_POLICY.md). Nada é gravado nas preferências de superfície; a suspensão é uma máscara em memória.

| Chave | Padrão | Domínio | Descrição |
| --- | --- | --- | --- |
| `energymode` | 0 | 0–1 | 0 nunca suspende o vidro; 1 suspende nas superfícies escolhidas quando a bateria está abaixo do limite |
| `energythreshold` | 20 | inteiro 5–50 % | Nível de bateria em que o vidro é suspenso (nível menor ou igual ao limite) |
| `energyhysteresis` | 5 | inteiro 2–15 pontos | Pontos acima do limite em que o vidro volta |
| `energycharging` | 1 | booleano | Mantém o vidro enquanto o aparelho carrega |
| `energysurfaces` | 127 | inteiro 1–127 | Máscara das superfícies afetadas: 1 pop-up, 2 bloqueio, 4 central, 8 Central de controle, 16 Live Updates, 32 Now Bar, 64 toasts |
| `energysaver` | 0 | booleano | Também suspende o vidro enquanto a Economia de bateria do sistema estiver ligada (comportamento antigo) |

## InstallerX — diálogo de operação

Parâmetros próprios do diálogo de operação do InstallerX (diálogo Material e folha Miuix); nenhum é compartilhado com outra superfície. `ix.*` é lido pelo processo do InstallerX a cada diálogo (ao vivo); `sf.ix*` é compilado pelo compositor (exige reiniciar o userspace). A lente do compositor só marca o diálogo quando `debug.oulg.sf.clear` publica `ix:1`.

| Chave | Padrão | Descrição |
| --- | --- | --- |
| `ix.dim` | 0.40 | Diálogo do InstallerX: escurecimento do sistema atrás do diálogo (0–1: 0 nenhum, 1 preto; substitui o valor pedido pelo app; ao vivo) |
| `ix.tint` | 32 | Diálogo do InstallerX: alpha da película escura da própria superfície sobre o vidro (0–255; ao vivo) |
| `ix.blur` | 16 | Diálogo do InstallerX: blur do cartão em px com a lente do compositor, independente do blur externo, no mínimo 10 (0–150; ao vivo) |
| `ix.outblur` | 0 | Diálogo do InstallerX: blur do sistema atrás do diálogo, fora do cartão, em px (0–150; 0 = o que o app pedir; ao vivo) |
| `sf.ix` | 0 | Diálogo do InstallerX: compila a lente de superfície inteira do compositor (0–1; exige reiniciar o userspace) |
| `sf.ixlens` | 0.25 | Diálogo do InstallerX: ampliação do fundo em toda a superfície (domo, 0–0.6; exige reiniciar o userspace) |
| `sf.ixamp` | 0.30 | Diálogo do InstallerX: deslocamento do corte na borda (0–0.5, limitado a (0.75 − lente) / 1.5; exige reiniciar o userspace) |
| `sf.ixband` | 0.85 | Diálogo do InstallerX: largura do chanfro refrativo em fração do raio do canto (0.1–1; exige reiniciar o userspace) |
| `sf.ixdisp` | 0.08 | Diálogo do InstallerX: separação cromática proporcional à refração (0–0.3; exige reiniciar o userspace) |
| `sf.ixlift` | 0.35 | Diálogo do InstallerX: clareamento tonal do vidro sem véu branco (0–2; exige reiniciar o userspace) |
| `sf.ixsat` | 1.15 | Diálogo do InstallerX: saturação do fundo refratado (0.5–2; exige reiniciar o userspace) |
| `sf.ixlight` | 0.50 | Diálogo do InstallerX: luz de borda do compositor (0–2; 0 = nenhuma; exige reiniciar o userspace) |
| `sf.ixlwidth` | 16 | Diálogo do InstallerX: alcance da luz que penetra em px (1.5–64; exige reiniciar o userspace) |
| `sf.ixbody` | 0.20 | Diálogo do InstallerX: clareia o corpo do vidro em direção a um nível claro, como a luz espalhada da lock screen; nunca escurece. 0 desliga (0–0.6; exige reiniciar o userspace) |
| `sf.ixrim` | 0.60 | Diálogo do InstallerX: reflexo frio no chanfro, mais claro em cima, como o da lock screen. 0 desliga (0–1; exige reiniciar o userspace) |
| `sf.ixline` | 0.62 | Diálogo do InstallerX: linha fina e clara no contorno, a aresta do vidro. 0 desliga (0–1; exige reiniciar o userspace) |
| `sf.ixprism` | 2.0 | Diálogo do InstallerX: separa o contorno em vermelho por fora e azul por dentro, em px: as cores que a aresta joga para o lado. 0 = contorno branco (0–4; exige reiniciar o userspace) |
| `sf.ixspec` | 0.20 | Diálogo do InstallerX: faixa de brilho no meio do chanfro, voltada para a luz de cima. 0 desliga (0–1; exige reiniciar o userspace) |
| `sf.ixveil` | 0.25 | Diálogo do InstallerX: parte da luz da borda que avança para dentro do vidro, até o alcance da luz de borda (0–0.6; exige reiniciar o userspace) |
| `sf.ixundim` | 0.40 | Diálogo do InstallerX: segue o escurecimento atrás do diálogo (ix.dim) e o desfaz dentro do cartão (0–0.95; exige reiniciar o userspace) |
| `sf.ixabsorb` | 0.18 | Diálogo do InstallerX: uma faixa fina logo dentro do contorno absorve parte da luz, mais no lado oposto à luz; só sobre fundo claro. 0 desliga (0–0.5; exige reiniciar o userspace) |
