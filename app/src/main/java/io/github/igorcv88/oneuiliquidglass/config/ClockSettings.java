package io.github.igorcv88.oneuiliquidglass.config;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Clock glass material, parameter by parameter, in physical units. Stored as canonical decimal
 * strings beside the product flags, exported in presets and backups with their exact value, and
 * published in the same snapshot; SystemUI reads them through {@link ConfigClient#override(String)}.
 * Out-of-range or malformed values never reach SystemUI.
 *
 * <p>The three percentage levels of round 6 ({@link #REFRACTION}, {@link #BLUR}, {@link #LIGHT})
 * stay readable so older backups import; each one only scales its default while the matching
 * physical parameter is unset.</p>
 */
public final class ClockSettings {
    /** One parameter: key, group, unit, range, step, default and the texts shown in the app. */
    public record Param(String key, String group, String title, String help, String unit, double min, double max,
            double step, double def) {
        public int decimals() {
            return Math.max(0, BigDecimal.valueOf(step).stripTrailingZeros().scale());
        }

        public String format(double v) {
            return BigDecimal.valueOf(v).setScale(decimals(), RoundingMode.HALF_UP).toPlainString();
        }

        public String defaultText() {
            return format(def);
        }

        /** Nearest valid value on the step grid, clamped to the range. */
        public double snap(double v) {
            double c = Math.max(min, Math.min(max, v));
            double snapped = min + Math.round((c - min) / step) * step;
            return Double.parseDouble(format(Math.max(min, Math.min(max, snapped))));
        }
    }

    public static final String GROUP_REFRACTION = "refraction", GROUP_BEVEL = "bevel", GROUP_LIGHT = "light",
            GROUP_BODY = "body";
    public static final List<String> GROUPS = List.of(GROUP_REFRACTION, GROUP_BEVEL, GROUP_LIGHT, GROUP_BODY);
    /** Clock geometry, not material: shown beside the Depth toggle, never in the material groups. */
    public static final String GROUP_LAYOUT = "layout";
    /**
     * Depth on: uniform vertical expansion of every digit, percent of the room between Samsung's
     * min rects and the most restrictive free height (capped by Samsung's maxRects). Read by the
     * lock screen (aod.fa6) and the editor (StretchMeasure) through the same function.
     */
    public static final String DEPTH_EXPANSION = "clock.depth.expansion";
    /**
     * Lock-screen notification stack position: 0 Samsung, 1 Inferior (anchored above Samsung's
     * bottom margin through the stack's own layout start), 2 Adaptativo (reserved; Inferior until it
     * ships). See clock.NotificationAnchor.
     */
    public static final String NOTIF_ANCHOR = "clock.notif.anchor";
    /** R22: which mask Depth uses: 0 automatic, 1 subject (ObjectCapture), 2 landscape (sky/horizon). */
    public static final String DEPTH_MODE = "clock.depth.mode";
    /** Temporary R30 landscape composition A/B; no geometry or material parameter. */
    public static final String LANDSCAPE_EXPERIMENT = "clock.depth.landscape.experiment";
    /** R19 layout controls. */
    public static final String LOCK_ICON_HIDDEN = "clock.lock.icon.hidden", CLOCK_TOP = "clock.position.top",
            DATE_SIZE = "clock.date.size", DATE_WEIGHT = "clock.date.weight", DATE_GAP = "clock.date.gap",
            DATE_GLASS = "clock.date.glass";

    public static final String AMPLITUDE = "clock.refract.amplitude", IOR = "clock.refract.ior",
            DISPERSION = "clock.refract.dispersion", BEVEL_RATIO = "clock.bevel.ratio", BEVEL_MIN = "clock.bevel.min",
            BEVEL_MAX = "clock.bevel.max", INTENSITY = "clock.light.intensity", ANGLE = "clock.light.angle",
            RIM_WIDTH = "clock.rim.width", RIM_KEY = "clock.rim.key", RIM_BACK = "clock.rim.back",
            FRESNEL = "clock.rim.fresnel", INNER = "clock.rim.inner", ADAPT = "clock.light.adapt",
            SHADE = "clock.body.shade", LIFT = "clock.body.lift", SATURATION = "clock.body.saturation",
            BLUR_SIGMA = "clock.body.blur", SHEEN = "clock.body.sheen";

    private static final Map<String, Param> PARAMS = new LinkedHashMap<>();

    static {
        p(AMPLITUDE, GROUP_REFRACTION, "Deslocamento da refração", "Quanto o fundo se desloca na borda dos números, no ponto mais inclinado do bisel. Independente da largura do bisel, mas nunca passa de 0,45 × a largura do bisel (acima disso a imagem dobraria): para mais deslocamento, aumente também a largura do bisel e o bisel máximo.", "px", 0, 20, .1, 3);
        p(IOR, GROUP_REFRACTION, "Índice de refração", "Forma da curva de deslocamento ao longo do bisel (1,5 = vidro). Valores altos concentram a refração perto da borda.", "", 1.05, 2.4, .01, 1.5);
        p(DISPERSION, GROUP_REFRACTION, "Dispersão RGB", "Diferença de deslocamento entre vermelho e azul na borda (franja colorida).", "", 0, .3, .01, .06);
        p(BEVEL_RATIO, GROUP_BEVEL, "Largura do bisel", "Faixa da borda que refrata, como fração da meia espessura local do traço. Valores baixos dão uma placa plana; altos, um tubo.", "×", .05, 1, .01, 0.3);
        p(BEVEL_MIN, GROUP_BEVEL, "Bisel mínimo", "Largura mínima do bisel em traços finos.", "px", .5, 10, .1, 2);
        p(BEVEL_MAX, GROUP_BEVEL, "Bisel máximo", "Largura máxima do bisel em traços largos (relógio expandido).", "px", 2, 40, .5, 8);
        p(INTENSITY, GROUP_LIGHT, "Intensidade da iluminação", "Ganho de todos os termos de luz (borda, Fresnel, linha interna, sombra e véu). Zero mostra só o fundo transmitido.", "×", 0, 2, .01, 1);
        p(ANGLE, GROUP_LIGHT, "Direção da luz", "Direção de desempate da luz, em graus (0 = da direita, 90 = de baixo, 180 = da esquerda, 270 = de cima). A direção efetiva vem do gradiente de luminância do papel de parede; este ângulo só pesa quando o fundo tem um lado claramente mais claro.", "°", 0, 359, 1, 236);
        p(RIM_WIDTH, GROUP_LIGHT, "Largura do reflexo de borda", "Largura da linha especular no contorno, independente do bisel.", "px", .5, 6, .1, 1.0);
        p(RIM_KEY, GROUP_LIGHT, "Reflexo do lado iluminado", "Brilho da borda voltada para o lado mais claro do papel de parede (em fundo uniforme, o reflexo é a média dos dois lados, igual em todo o contorno).", "", 0, 1, .01, 0.45);
        p(RIM_BACK, GROUP_LIGHT, "Reflexo do lado oposto", "Brilho da borda do lado contrário (o vidro reflete dos dois lados).", "", 0, 1, .01, 0.05);
        p(FRESNEL, GROUP_LIGHT, "Fresnel", "Clareamento uniforme no contorno, sem direção.", "", 0, .3, .005, 0.02);
        p(INNER, GROUP_LIGHT, "Linha interna em fundo claro", "Linha escura logo dentro do reflexo, proporcional ao brilho do fundo: separa o número de papéis de parede claros.", "", 0, .6, .01, 0.35);
        p(ADAPT, GROUP_LIGHT, "Adaptação ao fundo", "Quanto o reflexo se adapta à luminância local do papel de parede (mais forte no escuro, mais fraco no claro).", "", 0, .6, .01, 0.4);
        p(SHADE, GROUP_BODY, "Relevo do bisel", "Volume do traço: ao longo do bisel, clareia o lado voltado para a luz e escurece o oposto (com metade da força). A direção vem do gradiente do papel de parede (do ângulo da luz em fundo uniforme). Zero deixa o vidro plano, só com transmissão e borda.", "", 0, 3, .01, 2);
        p(LIFT, GROUP_BODY, "Véu leitoso", "Vidro fosco: clareia o corpo preservando a cor (mais nos tons escuros, quase nada nos claros), com um leve toque leitoso.", "", 0, .4, .01, 0.3);
        p(SATURATION, GROUP_BODY, "Saturação transmitida", "Saturação do fundo visto através do número.", "×", .5, 2, .01, 1.12);
        p(SHEEN, GROUP_BODY, "Brilho do corpo", "Reflexo suave distribuído pelo corpo do número, mais forte do lado voltado para a luz (gradiente, não só a borda). Zero deixa o corpo só com a transmissão.", "", 0, .4, .01, 0);
        p(DEPTH_EXPANSION, GROUP_LAYOUT, "Expansão com Depth", "Com Depth ativo, todos os números crescem igualmente na vertical: 0% = altura mínima da Samsung, 100% = a maior altura realmente livre para todos (até widgets, atalhos e o fim da área do relógio), também além do máximo padrão da Samsung. Vale para o editor e para a tela de bloqueio.", "%", 0, 100, 5, 100);
        p(DEPTH_MODE, GROUP_LAYOUT, "Modo do Depth", "0 = automático: a máscara que o relógio realmente cruza, com legibilidade; 1 = sujeito: pessoa ou objeto da Samsung (paisagem se não houver); 2 = paisagem: o relógio atrás de montanhas, prédios e árvores e na frente do céu, também em fotos com pessoas. Sem horizonte confiável, o relógio fica inteiro.", "", 0, 2, 1, 0);
        p(LANDSCAPE_EXPERIMENT, GROUP_LAYOUT, "Diagnóstico de paisagem (R31)", "Comparação temporária: A = R30 sem sombra, E = matte regularizado, F = matte com influência óptica do primeiro plano. Os modos B, C e D continuam disponíveis para diagnóstico.", "", 0, 5, 1, 0);
        p(NOTIF_ANCHOR, GROUP_LAYOUT, "Posição das notificações", "Na tela de bloqueio: 0 = posição da Samsung, logo abaixo do relógio; 1 = ancoradas embaixo, acima dos atalhos, liberando o espaço sob o relógio (a quantidade exibida não muda); 2 = adaptativo: abaixo do rosto ou da cabeça do sujeito da foto; se não couberem, menos cartões visíveis e o restante na prateleira de excedentes da Samsung.", "", 0, 2, 1, 0);
        p(LOCK_ICON_HIDDEN, GROUP_LAYOUT, "Ocultar o cadeado", "1 = esconde o cadeado da Samsung acima do relógio e libera o espaço que ele reserva (o toque de acessibilidade, a descrição e a animação de reconhecimento facial continuam). 0 = cadeado visível.", "", 0, 1, 1, 0);
        p(CLOCK_TOP, GROUP_LAYOUT, "Posição vertical do relógio", "Sobe o relógio a partir da posição da Samsung: 0% = posição da Samsung, 100% = o mais alto possível (logo abaixo da barra de status e do recorte da câmera com o cadeado oculto; logo abaixo do cadeado com ele visível).", "%", 0, 100, 5, 0);
        p(DATE_SIZE, GROUP_LAYOUT, "Tamanho da data", "Tamanho do texto da data em relação ao da Samsung (com o estilo de data ativo).", "%", 70, 160, 5, 100);
        p(DATE_WEIGHT, GROUP_LAYOUT, "Peso da data", "Espessura da fonte da data (Roboto variável): 300 = leve, 400 = regular, 600 = semibold, 800 = extra negrito.", "", 300, 800, 50, 600);
        p(DATE_GAP, GROUP_LAYOUT, "Distância entre data e hora", "Afasta (positivo) ou aproxima (negativo) a data dos números do relógio.", "dp", -40, 80, 2, 0);
        p(DATE_GLASS, GROUP_LAYOUT, "Data translúcida", "1 = a data recebe o tratamento translúcido próprio (independente do vidro dos números), mais opaco nos pesos finos para manter a leitura. 0 = cor sólida da Samsung.", "", 0, 1, 1, 1);
        p(BLUR_SIGMA, GROUP_BODY, "Desfoque do fundo", "Desfoque gaussiano do papel de parede transmitido (sigma em pixels da superfície). Zero deixa o fundo nítido.", "px", 0, 24, .1, 10);
    }

    private static void p(String key, String group, String title, String help, String unit, double min, double max,
            double step, double def) {
        PARAMS.put(key, new Param(key, group, title, help, unit, min, max, step, def));
    }

    /** Round-6 levels, percent of the calibrated default: kept for older backups. */
    public static final String REFRACTION = "clock.glass.refraction";
    public static final String BLUR = "clock.glass.blur";
    public static final String LIGHT = "clock.glass.light";
    public static final List<String> LEGACY = List.of(REFRACTION, BLUR, LIGHT);
    public static final int MIN = 0, MAX = 200, STEP = 10, DEFAULT = 100;

    /** Every stored clock key: physical parameters first, then the legacy levels. */
    public static final List<String> KEYS;

    static {
        List<String> keys = new ArrayList<>(PARAMS.keySet());
        keys.addAll(LEGACY);
        KEYS = Collections.unmodifiableList(keys);
    }

    public static Param param(String key) {
        return PARAMS.get(key);
    }

    public static List<Param> params() {
        return List.copyOf(PARAMS.values());
    }

    public static List<Param> group(String group) {
        List<Param> out = new ArrayList<>();
        for (Param p : PARAMS.values()) if (p.group().equals(group)) out.add(p);
        return out;
    }

    public static boolean known(String key) {
        return PARAMS.containsKey(key) || LEGACY.contains(key);
    }

    /**
     * Canonical value or IllegalArgumentException: in range, on the step grid (to the step's
     * decimals), written with exactly those decimals, so a backup stores the number shown.
     */
    public static String validate(String key, String raw) {
        if (!known(key) || raw == null) throw new IllegalArgumentException(key);
        Param p = PARAMS.get(key);
        if (p == null) {
            int v = Integer.parseInt(raw.trim());
            if (v < MIN || v > MAX || v % STEP != 0) throw new IllegalArgumentException(key + "=" + raw);
            return Integer.toString(v);
        }
        BigDecimal v;
        try {
            v = new BigDecimal(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + "=" + raw, e);
        }
        double d = v.doubleValue();
        if (!Double.isFinite(d) || d < p.min() - 1e-9 || d > p.max() + 1e-9) throw new IllegalArgumentException(key + "=" + raw);
        double steps = (d - p.min()) / p.step();
        if (Math.abs(steps - Math.rint(steps)) > 1e-6) throw new IllegalArgumentException(key + "=" + raw + " step");
        return p.format(d);
    }

    /** SystemUI side: a legacy level as a factor (1 = calibrated), default when absent or invalid. */
    public static float factor(String raw) {
        if (raw == null) return 1f;
        try {
            int v = Integer.parseInt(raw.trim());
            return v < MIN || v > MAX ? 1f : v / 100f;
        } catch (NumberFormatException e) {
            return 1f;
        }
    }

    /** Value of a parameter from stored strings; default (scaled by its legacy level) when unset. */
    /** The last text read per key and its value: the lock clock asks on every frame of the shade window. */
    private record Parsed(String raw, boolean valid, double value) { }
    private static final Map<String, Parsed> PARSED = new java.util.concurrent.ConcurrentHashMap<>();
    private static Parsed parse(String key, String raw) {
        try { return new Parsed(raw, true, Double.parseDouble(validate(key, raw))); }
        catch (IllegalArgumentException e) { return new Parsed(raw, false, 0); }
    }
    public static double value(String key, Function<String, String> stored) {
        Param p = PARAMS.get(key);
        String raw = stored.apply(key);
        if (raw != null) {
            Parsed known = PARSED.get(key);
            if (known == null || !known.raw().equals(raw)) PARSED.put(key, known = parse(key, raw));
            if (known.valid()) return known.value();
            // Corrupt value: default below.
        }
        String legacy = legacyOf(key);
        return legacy == null ? p.def() : p.def() * factor(stored.apply(legacy));
    }

    /**
     * The three basic controls at the top of the Clock page. Each edits its canonical physical
     * parameter, never a separate level: percent = value / default × 100 (100% = calibrated default).
     */
    public static final List<String> SIMPLE = List.of(AMPLITUDE, BLUR_SIGMA, INTENSITY);
    public static final int SIMPLE_MIN = 0, SIMPLE_MAX = 200, SIMPLE_STEP = 5;

    /** Physical value as percent of its default (exact, may lie between slider steps). */
    public static double percent(String key, double value) {
        Param p = PARAMS.get(key);
        return p.def() == 0 ? 0 : value / p.def() * 100.0;
    }

    /** Canonical physical value for a basic-control percent: default × percent, on the parameter grid. */
    public static String fromPercent(String key, double percent) {
        Param p = PARAMS.get(key);
        return p.format(p.snap(p.def() * percent / 100.0));
    }

    /**
     * The slider step whose written value is exactly this value (nearest to the exact percent when
     * the parameter grid maps several steps to it), or null when the value is custom.
     */
    public static Integer simplePercent(String key, double value) {
        String v = PARAMS.get(key).format(value);
        Integer best = null;
        double exact = percent(key, value);
        for (int pct = SIMPLE_MIN; pct <= SIMPLE_MAX; pct += SIMPLE_STEP)
            if (fromPercent(key, pct).equals(v) && (best == null || Math.abs(pct - exact) < Math.abs(best - exact)))
                best = pct;
        return best;
    }

    public static boolean onSimpleGrid(String key, double value) {
        return simplePercent(key, value) != null;
    }

    /**
     * Legacy levels folded into the physical parameters: for each round-6 level present, the
     * physical value it resolved to (only where the physical parameter is unset) and the level's
     * removal (value null). Applied to imports and once to stored preferences, so a single source
     * of truth remains. Empty when there is nothing to migrate.
     */
    public static Map<String, String> migrateLegacy(Function<String, String> stored) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : SIMPLE) {
            String legacy = legacyOf(key);
            String level = stored.apply(legacy);
            if (level == null) continue;
            if (stored.apply(key) == null) {
                Param p = PARAMS.get(key);
                out.put(key, p.format(p.snap(p.def() * factor(level))));
            }
            out.put(legacy, null);
        }
        return out;
    }

    static String legacyOf(String key) {
        return switch (key) {
            case AMPLITUDE -> REFRACTION;
            case BLUR_SIGMA -> BLUR;
            case INTENSITY -> LIGHT;
            default -> null;
        };
    }

    /**
     * Contour defaults before R21 (rim width 1.2 px, key 0.6, inner line 0.6). "Restore" used to
     * write the default text, so a device that restored once keeps these as explicit values and
     * never receives a later default (R21 audit: gains rimKey=0.60 inner=0.60 rimWidth=1.20).
     */
    public static final Map<String, Double> FORMER_DEFAULTS = Map.of(RIM_WIDTH, 1.2, RIM_KEY, 0.6, INNER, 0.6);

    /** Stored keys whose value is exactly a former default: candidates for the explicit migration. */
    public static List<String> formerDefaults(Function<String, String> stored) {
        List<String> out = new ArrayList<>();
        for (String key : List.of(RIM_WIDTH, RIM_KEY, INNER)) {
            String raw = stored.apply(key);
            if (raw == null) continue;
            try {
                if (Math.abs(Double.parseDouble(raw.trim()) - FORMER_DEFAULTS.get(key)) < 1e-9) out.add(key);
            } catch (NumberFormatException ignored) {
                // Not a number: validate() rejects it anyway.
            }
        }
        return out;
    }

    /** All parameter values, keyed, for one snapshot of the stored strings. */
    public static Map<String, Double> values(Function<String, String> stored) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (String key : PARAMS.keySet()) out.put(key, value(key, stored));
        return out;
    }

    private ClockSettings() {}
}
