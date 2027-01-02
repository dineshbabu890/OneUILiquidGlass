package io.github.igorcv88.oneuiliquidglass.config;

import java.util.*;

/**
 * Presentation catalogue for every registry key: everyday name, one-line hint, help, where it
 * appears, how its value reads and what the preview can honestly show. Contract data (type,
 * range, default, owner) stays in the generated {@link SettingsRegistry}; nothing here changes a
 * default, clamp or renderer branch.
 */
public final class Controls {
    public enum Surface {
        HEADSUP("headsup", "Pop-up"),
        KEYGUARD("keyguard", "Bloqueio"),
        SHADE("shade", "Central");

        public final String id, label;

        Surface(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public static Surface of(String id) {
            for (Surface s : values()) if (s.id.equals(id)) return s;
            return HEADSUP;
        }
    }

    /** Groups ordered by perceived effect, not by implementation. */
    public enum Section {
        GLASS("Vidro e desfoque"),
        EDGES("Bordas e reflexos"),
        COLOR("Cor e contraste"),
        BEHAVIOR("Comportamento"),
        MOTION("Lente e movimento"),
        LENS_TUNING("Lente dinâmica"),
        /** Central only, with its own opt-in: drawn as one block of its own (SurfacesPage). */
        QUICK_SETTINGS("Central de controle"),
        /** Settings › Energia only: never listed on Surfaces, in Search or in Technical. */
        ENERGY("Energia"),
        /** InstallerX › diálogo de operação only (ui/InstallerXSheet): never on Surfaces, Search or Technical. */
        INSTALLERX("InstallerX"),
        TECHNICAL("Técnico");

        public final String label;

        Section(String label) {
            this.label = label;
        }
    }

    /** STANDARD rows appear in their group; ADVANCED inside "Avançado"; TECHNICAL in a
     * collapsed surface-specific section and the full catalogue; INTERNAL is never edited. */
    public enum Tier {
        STANDARD,
        ADVANCED,
        TECHNICAL,
        INTERNAL
    }

    public enum Format {
        PX,
        PERCENT_255,
        PERCENT_1,
        GAIN,
        PLAIN,
        MS,
        HZ,
        DP,
        DEGREES,
        COUNT,
        CHOICE,
        TOGGLE,
        COLOR,
        READONLY
    }

    /** What the offline preview can show for a key. */
    public enum Preview {
        /** Drawn with the same quantity the device uses, scaled to the sample. */
        FAITHFUL,
        /** A readable exaggeration of the direction of the effect, not its physics. */
        DIDACTIC,
        /** Timing, gating or measurement: no picture can show it; test on the phone. */
        BEHAVIOR,
        /**
         * An optical effect only the compositor or SystemUI draws (edge light, lens material,
         * highlight weights): visual, but the in-app sample does not reproduce it.
         */
        ON_DEVICE,
        /** Diagnostics, sampling plumbing or state. */
        NONE
    }

    /** Preview channel a key drives; see ui.PreviewParams. */
    public enum Channel {
        BLUR,
        CORE_BLUR,
        LENS,
        DARK_FILL,
        REGION,
        LIGHT_ALPHA,
        LIGHT_TONE,
        RIM,
        GLINT,
        SHEEN,
        OPTICS,
        OUTLINE,
        EDGE_SHADOW,
        VEIL,
        TEXT_SWAP,
        SATURATION,
        COOL,
        LIGHT_ANGLE,
        FLATTEN,
        CORE_DIM,
        PANEL_DIM,
        PILL,
        PILL_BLUR,
        HEADER_GAP,
        TINT,
        NONE
    }

    public static final class Control {
        public final String key, title, hint, help, autoLabel, feature;
        /** Label shown for the value 0 when it means "native" (not a sentinel), or null. */
        public final String offLabel;
        public final Section section;
        public final Tier tier;
        public final Format format;
        public final Preview preview;
        public final Channel channel;
        public final Set<Surface> surfaces;
        /** Slider step of this control; 0 keeps the registry step. */
        public final double step;
        /** Choice value -> {label, description}; insertion order is display order. */
        public final Map<String, String[]> choices;

        Control(Builder b) {
            key = b.key;
            title = b.title;
            hint = b.hint;
            help = b.help;
            autoLabel = b.autoLabel;
            offLabel = b.offLabel;
            feature = b.feature;
            section = b.section;
            tier = b.tier;
            format = b.format;
            preview = b.preview;
            channel = b.channel;
            surfaces = Collections.unmodifiableSet(b.surfaces);
            step = b.step;
            choices = Collections.unmodifiableMap(b.choices);
        }

        public SettingSpec spec() {
            return SettingsRegistry.get(key);
        }

        public boolean on(Surface s) {
            return surfaces.contains(s);
        }

        /** The compositor reads it only when a shader compiles (helper restart). */
        public boolean needsRestart() {
            return key.startsWith("sf.");
        }
    }

    static final class Builder {
        final String key;
        String title, hint = "", help = "", autoLabel, offLabel, feature;
        Section section = Section.TECHNICAL;
        Tier tier = Tier.TECHNICAL;
        Format format = Format.PLAIN;
        Preview preview = Preview.NONE;
        Channel channel = Channel.NONE;
        double step;
        final EnumSet<Surface> surfaces = EnumSet.noneOf(Surface.class);
        final Map<String, String[]> choices = new LinkedHashMap<>();

        Builder(String key, String title) {
            this.key = key;
            this.title = title;
        }

        Builder hint(String s) {
            hint = s;
            return this;
        }

        Builder help(String s) {
            help = s;
            return this;
        }

        Builder in(Section s, Tier t) {
            section = s;
            tier = t;
            return this;
        }

        Builder on(Surface... s) {
            surfaces.addAll(Arrays.asList(s));
            return this;
        }

        Builder all() {
            return on(Surface.values());
        }

        Builder fmt(Format f) {
            format = f;
            return this;
        }

        Builder auto(String label) {
            autoLabel = label;
            return this;
        }

        Builder off(String label) {
            offLabel = label;
            return this;
        }

        Builder feature(String f) {
            feature = f;
            return this;
        }

        Builder show(Preview p, Channel c) {
            preview = p;
            channel = c;
            return this;
        }

        /** A coarser slider step than the registry's, for values read as whole numbers. */
        Builder step(double s) {
            step = s;
            return this;
        }

        Builder choice(String value, String label, String description) {
            choices.put(value, new String[] {label, description});
            return this;
        }
    }

    private static final Map<String, Control> ALL = new LinkedHashMap<>();
    private static final Surface HU = Surface.HEADSUP, KG = Surface.KEYGUARD, SH = Surface.SHADE;
    private static final Section GLASS = Section.GLASS,
            EDGES = Section.EDGES,
            COLOR = Section.COLOR,
            BEHAVIOR = Section.BEHAVIOR,
            MOTION = Section.MOTION,
            LENS = Section.LENS_TUNING,
            QS = Section.QUICK_SETTINGS,
            ENERGY = Section.ENERGY,
            IX = Section.INSTALLERX,
            TECH = Section.TECHNICAL;
    private static final Tier STD = Tier.STANDARD, ADV = Tier.ADVANCED, TEC = Tier.TECHNICAL;
    private static final Preview FAITH = Preview.FAITHFUL,
            DIDACTIC = Preview.DIDACTIC,
            BEHAV = Preview.BEHAVIOR,
            DEVICE = Preview.ON_DEVICE;

    private static Builder c(String key, String title) {
        return new Builder(key, title);
    }

    private static void put(Builder b) {
        if (ALL.put(b.key, new Control(b)) != null) throw new IllegalStateException(b.key);
    }

    static {
        // Vidro e desfoque
        put(c("liveradius", "Desfoque").fmt(Format.PX).in(GLASS, STD).on(HU, KG)
                .hint("Quanto o fundo fica borrado")
                .help("Desfoque do vidro padrão no pop-up. No bloqueio vale também enquanto o"
                        + " desfoque do bloqueio estiver em Automático. Valores baixos deixam o"
                        + " fundo legível; altos, um vidro fosco uniforme.")
                .show(FAITH, Channel.BLUR));
        put(c("liveshaderadius", "Desfoque").fmt(Format.PX).in(GLASS, STD).on(SH)
                .hint("Quanto o fundo fica borrado em cada cartão")
                .help("Desfoque próprio de cada cartão da central no vidro padrão. O painel já"
                        + " borra o fundo inteiro, então o cartão precisa de menos.")
                .show(FAITH, Channel.BLUR));
        put(c("kgblurradius", "Desfoque").fmt(Format.PX).in(GLASS, STD).on(KG)
                .auto("Automático")
                .help("Desfoque dos cartões da tela de bloqueio. Em Automático segue o desfoque"
                        + " do pop-up (vidro padrão) ou o desfoque sob a lente (lente dinâmica).")
                .show(FAITH, Channel.BLUR));
        put(c("semradiuslens", "Desfoque sob a lente").fmt(Format.PX).in(GLASS, STD).on(HU, KG)
                .auto("Igual ao desfoque geral")
                .hint("Pouco desfoque deixa detalhe para a lente curvar")
                .help("Desfoque do sistema sob os cartões com lente dinâmica. Com muito desfoque"
                        + " não sobra detalhe para a refração aparecer.")
                .show(FAITH, Channel.BLUR));
        put(c("semradius", "Desfoque geral").fmt(Format.PX).in(GLASS, ADV).on(SH)
                .auto("Automático")
                .help("Desfoque do sistema nos cartões sem lente quando o vidro padrão não está"
                        + " em uso, como os cartões da central com a lente dinâmica.")
                .show(FAITH, Channel.BLUR));
        put(c("livedarkfill", "Escurecimento").fmt(Format.PERCENT_255).in(GLASS, STD).on(HU)
                .hint("Preto sobre o vidro escuro")
                .help("Camada preta sobre o pop-up no tema escuro. Mais escurecimento aumenta o"
                        + " contraste do texto e esconde o fundo.")
                .show(FAITH, Channel.DARK_FILL));
        put(c("kgdarkfill", "Escurecimento").fmt(Format.PERCENT_255).in(GLASS, STD).on(KG)
                .hint("Preto sobre o vidro escuro")
                .help("Camada preta dentro dos cartões do bloqueio no tema escuro.")
                .show(FAITH, Channel.DARK_FILL));
        put(c("livedarkalpha", "Brilho do vidro escuro").fmt(Format.PERCENT_255).in(GLASS, ADV)
                .on(HU)
                .help("Branco translúcido que dá corpo ao vidro escuro do pop-up.")
                .show(FAITH, Channel.REGION));
        put(c("kgdarkalpha", "Brilho do vidro escuro").fmt(Format.PERCENT_255).in(GLASS, ADV)
                .on(KG)
                .help("Branco translúcido que dá corpo ao vidro escuro do bloqueio.")
                .show(FAITH, Channel.REGION));
        put(c("lightglass", "Opacidade do vidro claro").fmt(Format.PERCENT_1).in(GLASS, STD)
                .on(HU, KG)
                .hint("Usada no tema claro ou sobre fundos claros")
                .help("Opacidade do vidro claro no pop-up e no bloqueio. Mais opaco deixa o"
                        + " cartão mais branco que o app atrás dele.")
                .show(FAITH, Channel.LIGHT_ALPHA));
        put(c("shadelightglass", "Opacidade do vidro claro").fmt(Format.PERCENT_1)
                .in(GLASS, STD).on(SH)
                .hint("Usada no tema claro ou sobre fundos claros")
                .help("Opacidade do vidro claro dos cartões da central, separada do pop-up.")
                .show(FAITH, Channel.LIGHT_ALPHA));
        put(c("shadedarkglass", "Opacidade do vidro escuro").fmt(Format.PERCENT_1)
                .in(GLASS, STD).on(SH)
                .hint("Usada nos cartões com vidro escuro")
                .help("Aumenta ou reduz a opacidade do vidro escuro das notificações. Em 14%, mantém os materiais escuros anteriores; não altera o pop-up nem o bloqueio.")
                .show(FAITH, Channel.REGION));
        put(c("shadebodylift", "Brilho do corpo").fmt(Format.PLAIN).in(GLASS, STD).on(SH).step(.05)
                .hint("Clareia o que aparece através do vidro")
                .help("Clareia o corpo dos cartões da central com a mesma curva do sf.kclift das notificações do bloqueio: os tons médios sobem, preto e branco ficam. A opacidade do vidro não muda e o fundo mantém suas variações. Adaptativo: é o máximo sobre fundos escuros e médios (inclusive coloridos), diminui progressivamente em fundos claros e preserva regiões claras do fundo; mudanças do fundo entram suavemente. Sob texto claro, o corpo não passa do teto de luminância. Usa o fundo medido pela proteção Adaptativa. Padrão aprovado: 0,25; 0 desliga e volta ao material anterior. Não atua nos cartões refrativos da central desbloqueada. Sobre a tela de bloqueio, com a lente do bloqueio ativa, a central usa o clareamento das notificações do bloqueio no lugar deste.")
                .show(DEVICE, Channel.NONE));
        put(c("mediaart", "Opacidade da capa de mídia").fmt(Format.PERCENT_1).in(GLASS, STD).on(SH)
                .off("Capa nativa")
                .hint("Ajusta a transparência da capa sobre o vidro")
                .help("Opacidade da capa do álbum no player da central e no cartão de mídia das"
                        + " atividades ao vivo, de 50% a 100%. Com o vidro ativo, o fundo opaco e a"
                        + " película da Samsung saem e a capa deixa o vidro aparecer; os controles e"
                        + " a onda não mudam. 0% devolve a capa nativa.")
                .show(BEHAV, Channel.NONE));
        put(c("shadeblur", "Desfoque próprio por cartão").fmt(Format.TOGGLE).in(GLASS, ADV)
                .on(SH).feature("per_card_blur")
                .help("Cada cartão expandido ganha seu próprio desfoque em vez de usar só o do"
                        + " painel.")
                .show(DIDACTIC, Channel.BLUR));
        put(c("pillglass", "Vidro no resumo de ícones").fmt(Format.TOGGLE).in(GLASS, STD).on(KG)
                .hint("A pílula das notificações que não cabem")
                .help("Vidro claro na pílula de ícones do bloqueio. Desligado, volta a pílula"
                        + " cinza do sistema.")
                .show(FAITH, Channel.PILL));
        put(c("pillblur", "Desfoque do resumo").fmt(Format.PX).in(GLASS, ADV).on(KG)
                .help("Desfoque da pílula de ícones do bloqueio.")
                .show(FAITH, Channel.PILL_BLUR));
        put(c("semalpha", "Véu do desfoque do sistema").fmt(Format.PERCENT_255).in(COLOR, ADV)
                .all().auto("Automático")
                .help("Opacidade da cor aplicada pelo desfoque do sistema. Automático usa a cor"
                        + " de cada material.")
                .show(DIDACTIC, Channel.TINT));

        // Bordas e reflexos
        put(c("sflens", "Refração da borda").fmt(Format.PLAIN).in(EDGES, STD).on(HU)
                .feature("lens")
                .hint("Quanto o fundo se curva perto da borda")
                .help("Força da lente dinâmica no pop-up, em fração do bisel. Acima de 0,5 a"
                        + " borda pode espelhar o conteúdo. Muda sem reiniciar.")
                .show(FAITH, Channel.LENS));
        put(c("kglens", "Refração da borda").fmt(Format.PLAIN).in(EDGES, STD).on(KG)
                .feature("lens").auto("Igual ao pop-up")
                .hint("Quanto o fundo se curva perto da borda")
                .help("Força da lente dinâmica nos cartões do bloqueio. Igual ao pop-up usa a"
                        + " mesma força da refração do pop-up.")
                .show(FAITH, Channel.LENS));
        put(c("liverim", "Contorno").fmt(Format.GAIN).in(EDGES, STD).on(HU).feature("edge")
                .hint("Linha clara em volta do cartão")
                .help("Força da linha externa do pop-up, somada à intensidade das bordas.")
                .show(FAITH, Channel.RIM));
        put(c("kgrim", "Contorno").fmt(Format.GAIN).in(EDGES, STD).on(KG).feature("edge")
                .hint("Linha clara em volta do cartão")
                .help("Força da linha externa dos cartões do bloqueio.")
                .show(FAITH, Channel.RIM));
        put(c("popuplinegain", "Luz da linha externa").fmt(Format.GAIN).in(EDGES, ADV).on(HU)
                .feature("edge").hint("Ajuste fino da linha, sem aumentar a largura")
                .help("Multiplica somente a luz da linha externa Java do pop-up. Não muda Fresnel, reflexos internos, blur ou Now Bar.")
                .show(DEVICE, Channel.NONE));
        put(c("popuplinebase", "Brilho basal da linha").fmt(Format.PERCENT_1).in(EDGES, ADV).on(HU)
                .feature("edge").hint("Piso uniforme da linha, sem depender da luz")
                .help("Soma um brilho igual em todo o contorno Java do pop-up, também sobre fundo preto. Não muda a direção da luz, os picos nem o ganho da linha. 0 mantém a aparência aprovada.")
                .show(DEVICE, Channel.NONE));
        put(c("kglinegain", "Luz da linha externa").fmt(Format.GAIN).in(EDGES, ADV).on(KG)
                .feature("edge").hint("Ajuste fino da linha no bloqueio")
                .help("Multiplica somente a linha externa Java das notificações; a linha nativa da lente e a Now Bar continuam intactas.")
                .show(DEVICE, Channel.NONE));
        put(c("kglinebase", "Brilho basal da linha").fmt(Format.PERCENT_1).in(EDGES, ADV).on(KG)
                .feature("edge").hint("Piso uniforme da linha no bloqueio")
                .help("Soma um brilho igual em todo o contorno Java das notificações do bloqueio. Só atua com a óptica compartilhada do compositor ligada. 0 mantém a aparência aprovada.")
                .show(DEVICE, Channel.NONE));
        put(c("shadelinegain", "Luz da linha externa").fmt(Format.GAIN).in(EDGES, ADV).on(SH)
                .feature("edge").hint("Ajuste fino da linha dos cartões da central")
                .help("Multiplica somente a linha externa Java da central. Não muda brilho interno, preenchimento ou Now Bar.")
                .show(DEVICE, Channel.NONE));
        // Round R3: neutral / colourful gains of the unlocked shade (ShadeChroma); 1 = R2.
        put(c("shadebodyneutralgain", "Brilho do corpo sobre fundo neutro").fmt(Format.GAIN).in(COLOR, ADV).on(SH).step(.05)
                .hint("Preto, cinza e branco")
                .help("Multiplica o brilho do corpo dos cartões da central desbloqueada quando o fundo é neutro."
                        + " A mistura com o ganho colorido é contínua pela croma da cor amostrada. Teto, véu e"
                        + " opacidade não mudam; sobre branco o brilho do corpo já é zero. 1 mantém a aparência aprovada.")
                .show(DEVICE, Channel.NONE));
        put(c("shadebodychromagain", "Brilho do corpo sobre fundo colorido").fmt(Format.GAIN).in(COLOR, ADV).on(SH).step(.05)
                .hint("Fundos saturados")
                .help("Multiplica o brilho do corpo dos cartões da central desbloqueada quando o fundo é colorido."
                        + " Mantém matiz e proporções da cor; teto, véu e opacidade não mudam. 1 mantém a aparência aprovada.")
                .show(DEVICE, Channel.NONE));
        put(c("shadeedgeneutralgain", "Borda sobre fundo neutro").fmt(Format.GAIN).in(EDGES, ADV).on(SH).step(.05)
                .feature("edge").hint("Linha, brilho basal e difusão Java")
                .help("Multiplica o contorno Java dos cartões da central desbloqueada (linha externa, brilho basal,"
                        + " difusão e o contorno escuro sobre corpo claro) quando o fundo é neutro, inclusive branco."
                        + " Não altera a luz de borda do compositor (sf.srrim) nem o texto. 1 mantém a aparência aprovada.")
                .show(DEVICE, Channel.NONE));
        put(c("shadeedgechromagain", "Borda sobre fundo colorido").fmt(Format.GAIN).in(EDGES, ADV).on(SH).step(.05)
                .feature("edge").hint("Linha, brilho basal e difusão Java")
                .help("Multiplica o contorno Java dos cartões da central desbloqueada quando o fundo é colorido."
                        + " Não altera a luz de borda do compositor (sf.srrim) nem o texto. 1 mantém a aparência aprovada.")
                .show(DEVICE, Channel.NONE));
        put(c("shadelinebase", "Brilho basal da linha").fmt(Format.PERCENT_1).in(EDGES, ADV).on(SH)
                .feature("edge").hint("Piso uniforme da linha dos cartões da central")
                .help("Soma um brilho igual em todo o contorno dos cartões da central, inclusive nas partes sem luz direcional. 0 mantém a aparência aprovada.")
                .show(DEVICE, Channel.NONE));
        put(c("shadediffuse", "Difusão da borda").fmt(Format.PERCENT_1).in(EDGES, ADV).on(SH)
                .feature("edge").hint("Luz da borda que entra no vidro")
                .help("Espalha a luz da borda para dentro do cartão da central, mais forte junto ao contorno e no lado iluminado, sumindo no alcance. Vale quando o compositor não marca a central; com o mapa de tons da lente, use a difusão da lente. Padrão aprovado: 10%; 0 desliga.")
                .show(DEVICE, Channel.NONE));
        put(c("shadediffreach", "Alcance da difusão").fmt(Format.PX).in(EDGES, ADV).on(SH)
                .feature("edge").hint("Até onde a difusão entra no vidro")
                .help("Profundidade, em pixels, em que a difusão da borda some. Fica abaixo de 0,9 do raio do canto, para os cantos continuarem contínuos. Padrão aprovado: 48 px.")
                .show(DEVICE, Channel.NONE));
        put(c("liveglint", "Reflexo").fmt(Format.PERCENT_1).in(EDGES, STD).on(HU)
                .feature("glint")
                .hint("Brilho curto no canto iluminado")
                .help("Reflexo dentro do canto superior esquerdo do pop-up. Alto, cria um"
                        + " segundo arco que lembra uma bolha.")
                .show(FAITH, Channel.GLINT));
        put(c("kgglint", "Reflexo").fmt(Format.PERCENT_1).in(EDGES, STD).on(KG)
                .feature("glint").hint("Brilho curto no canto iluminado")
                .help("Reflexo no canto dos cartões do bloqueio.")
                .show(FAITH, Channel.GLINT));
        put(c("shadeglint", "Reflexo").fmt(Format.PERCENT_1).in(EDGES, STD).on(SH)
                .feature("glint").hint("Brilho curto no canto iluminado")
                .help("Reflexo no canto dos cartões da central.")
                .show(FAITH, Channel.GLINT));
        put(c("liveoptics", "Intensidade das bordas").fmt(Format.GAIN).in(EDGES, ADV).all()
                .feature("edge")
                .help("Ganho geral da luz nas bordas do vidro padrão: contorno, reflexo e"
                        + " brilho interno juntos.")
                .show(FAITH, Channel.OPTICS));
        put(c("livesheen", "Brilho no topo").fmt(Format.PERCENT_1).in(EDGES, ADV).all()
                .feature("edge")
                .help("Brilho suave no alto do cartão que some em direção à base.")
                .show(FAITH, Channel.SHEEN));
        put(c("lightoutline", "Contorno no vidro claro").fmt(Format.GAIN).in(EDGES, ADV)
                .on(HU, SH).feature("edge")
                .help("Contorno claro que marca o fim do cartão quando o vidro é claro sobre"
                        + " um app branco.")
                .show(FAITH, Channel.OUTLINE));
        put(c("lightedge", "Sombra da borda no vidro claro").fmt(Format.GAIN).in(EDGES, ADV)
                .on(HU, SH).feature("edge")
                .help("Sombra de espessura no lado oposto à luz, usada no vidro claro.")
                .show(DIDACTIC, Channel.EDGE_SHADOW));
        put(c("kgoptics", "Material da lente no bloqueio").fmt(Format.CHOICE).in(EDGES, ADV)
                .on(KG)
                .choice("1", "Material do bloqueio", "Desfoque mais largo e cores mais vivas")
                .choice("0", "Material do pop-up", "O mesmo material dos pop-ups")
                .help("Qual material a lente dinâmica usa nos cartões do bloqueio. Muda sem"
                        + " reiniciar.")
                .show(DEVICE, Channel.NONE));
        put(c("kgsharedoptics", "Óptica da Now Bar (comparação)").fmt(Format.TOGGLE).in(EDGES, ADV)
                .on(KG).feature("edge")
                .help("Desenha na notificação compacta a mesma óptica Java da Now Bar."
                        + " Manter o contorno estrutural nativo ligado preserva a profundidade;"
                        + " desligá-lo achatou o vidro nos testes do DZIF. Não altera o corpo nem o blur.")
                .show(DEVICE, Channel.NONE));
        put(c("huoptics", "Material da lente no pop-up").fmt(Format.CHOICE).in(EDGES, ADV)
                .on(HU)
                .choice("0", "Material do pop-up", "Padrão")
                .choice("1", "Material do bloqueio", "Para comparar no aparelho")
                .help("Permite testar o material do bloqueio nos pop-ups.")
                .show(DEVICE, Channel.NONE));

        // Cor e contraste
        put(c("veilmax", "Proteção de contraste").fmt(Format.PERCENT_1).in(COLOR, Tier.STANDARD)
                .on(HU, SH).feature("tonemap")
                .hint("Véu máximo para manter o texto legível")
                .help("Limite do véu medido sobre o fundo. Mais proteção deixa o texto legível"
                        + " sobre fundos difíceis; menos mantém o vidro mais transparente.")
                .show(FAITH, Channel.VEIL));
        put(c("shadeveilshare", "Alcance do véu comum").fmt(Format.PERCENT_1).in(COLOR, ADV).on(SH).step(.05)
                .help("Parte da pilha de notificações que o véu comum precisa deixar legível. 50%: decide o trecho"
                        + " típico; os cartões sobre partes claras ganham uma placa só atrás do texto e o resto fica"
                        + " sem véu. 80%: a parte mais clara decide e todos os cartões recebem o véu (R5i). A cor do"
                        + " texto continua uma só para todos os cartões. Ao vivo."));
        put(c("popuptone", "Contraste medido no pop-up").fmt(Format.TOGGLE).in(COLOR, Tier.STANDARD)
                .on(HU).feature("tonemap")
                .hint("Mede o fundo sob o pop-up")
                .help("O pop-up recebe um véu medido do fundo atrás dele. Desligado, texto"
                        + " branco pode ficar sobre um app branco.")
                .show(FAITH, Channel.VEIL));
        put(c("textswap", "Texto adaptativo").fmt(Format.TOGGLE).in(COLOR, Tier.STANDARD).all()
                .hint("Vidro claro ou escuro conforme o fundo")
                .help("Sobre um fundo do lado oposto ao tema, o cartão vira vidro claro (ou"
                        + " escuro) e troca a cor do texto. Desligado, só o véu é usado.")
                .show(FAITH, Channel.TEXT_SWAP));
        put(c("shadetone", "Proteção de legibilidade").fmt(Format.CHOICE).in(COLOR, Tier.STANDARD).on(SH)
                .feature("tonemap")
                .choice("3", "Adaptativa", "Mede o fundo ao abrir a central")
                .choice("2", "Véu fixo", "Mesmo véu em todos os cartões")
                .choice("1", "Mapa de tons da lente", "Exige a lente dinâmica")
                .choice("0", "Desligada", "Sem proteção")
                .help("Como a central protege o texto sobre apps claros ou escuros.")
                .show(DIDACTIC, Channel.VEIL));
        put(c("paneldim", "Escurecer o painel").fmt(Format.PERCENT_1).in(COLOR, Tier.STANDARD).on(SH)
                .hint("Mínimo fixo; 0 = só em último caso")
                .help("Escurecimento fixo do fundo da central com texto claro. Em 0, o fundo só escurece quando trocar"
                        + " a cor do texto não basta para ler todas as notificações.")
                .show(FAITH, Channel.PANEL_DIM));
        put(c("paneldimramp", "Entrada do escurecimento").fmt(Format.MS).in(COLOR, ADV).on(SH)
                .help("Tempo em que o escurecimento do painel entra depois da decisão de contraste."
                        + " 0 aplica de uma vez (comportamento anterior).")
                .show(BEHAV, Channel.NONE));
        put(c("shadehdr", "Contraste com vídeo HDR").fmt(Format.TOGGLE).in(COLOR, ADV).on(SH)
                .help("Com conteúdo HDR na tela, considera o escurecimento que o sistema aplica à central"
                        + " ao escolher a cor do texto.")
                .show(BEHAV, Channel.NONE));
        put(c("panelblurcap", "Desfoque do fundo da central").fmt(Format.PX).auto("Nativo").in(GLASS, STD).on(SH)
                .hint("Limita o blur atrás das notificações e controles")
                .help("Até 52 px, como observado com Theme Park ligado. -1 deixa a Samsung decidir (250 px foram medidos com Theme Park desligado). Não altera o blur individual dos cartões.")
                .show(BEHAV, Channel.NONE));
        put(c("panelnativegray", "Véu cinza da Samsung").fmt(Format.TOGGLE).in(COLOR, STD).on(SH)
                .help("Reaplica o ajuste de cor nativo da Samsung sobre o fundo do painel. Desligado remove esse ajuste, sem alterar o blur ou o vidro dos cartões.")
                .show(BEHAV, Channel.NONE));
        put(c("panelcolor", "Cor do fundo da central").fmt(Format.COLOR).in(COLOR, STD).on(SH)
                .hint("Escolha a cor e a opacidade do fundo, independentemente dos cartões")
                .help("Camada RGBA aplicada ao desfoque da janela da central. Transparente deixa o fundo sem tinta adicional. Não altera os fundos das notificações.")
                .show(BEHAV, Channel.NONE));
        put(c("lighttone", "Cor do vidro claro").fmt(Format.COLOR).in(COLOR, ADV).all()
                .help("Cor-base do vidro claro. Branco é o padrão.")
                .show(FAITH, Channel.LIGHT_TONE));
        put(c("stylelo", "Voltar ao vidro escuro abaixo de").fmt(Format.PERCENT_1)
                .in(COLOR, ADV).all()
                .help("Luminância média do fundo abaixo da qual o cartão volta a ser escuro.")
                .show(DIDACTIC, Channel.TEXT_SWAP));
        put(c("stylehi", "Passar ao vidro claro acima de").fmt(Format.PERCENT_1)
                .in(COLOR, ADV).all()
                .help("Luminância média do fundo a partir da qual o cartão vira vidro claro.")
                .show(DIDACTIC, Channel.TEXT_SWAP));
        put(c("shadecap", "Limite para texto claro").fmt(Format.PERCENT_1).in(COLOR, ADV)
                .on(HU, SH)
                .help("Luminância máxima do fundo sob texto claro antes de o véu escurecer.")
                .show(DIDACTIC, Channel.VEIL));
        put(c("shadelift", "Limite para texto escuro").fmt(Format.PERCENT_1).in(COLOR, ADV)
                .on(HU, SH)
                .help("Luminância mínima do fundo sob texto escuro antes de o véu clarear.")
                .show(DIDACTIC, Channel.VEIL));
        put(c("headertone", "Ajustar relógio e data").fmt(Format.TOGGLE).in(COLOR, ADV).on(SH)
                .help("O relógio, a data, a operadora e os ícones de status da central seguem o tom do fundo.")
                .show(BEHAV, Channel.NONE));
        put(c("icontone", "Ajustar ícone pequeno").fmt(Format.TOGGLE).in(COLOR, ADV).all()
                .help("O ícone monocromático da notificação acompanha a cor do texto.")
                .show(BEHAV, Channel.NONE));
        put(c("iconmode", "Origem dos ícones de notificações").fmt(Format.CHOICE).in(COLOR, ADV).all()
                .choice("0", "Desativado", "Mantém os ícones como o sistema os desenhou")
                .choice("1", "Sistema e serviços", "Padrão: preserva os aplicativos do usuário e seus packs")
                .choice("2", "Sistema e originais confirmados", "Trata aplicativos comuns só quando o ícone exibido corresponde ao original")
                .choice("3", "Todos", "Força o tratamento de ícones elegíveis, inclusive os personalizados")
                .help("Preserva avatares, capas e imagens de mídia. Opções completas nas configurações.")
                .show(BEHAV, Channel.NONE));
        put(c("iconcardsize", "Tamanho dos ícones das notificações").fmt(Format.PERCENT_1).in(COLOR, STD).all()
                .help("Tamanho do desenho dos ícones tratados nos cartões da central, pop-ups e bloqueio. Não modifica ícones preservados.")
                .show(BEHAV, Channel.NONE));
        put(c("statusiconsize", "Tamanho dos ícones da barra de status").fmt(Format.PERCENT_1).in(COLOR, STD).all()
                .help("Altera só o desenho dos ícones tratados na barra superior, sem reduzir os demais nem mudar a largura da posição reservada.")
                .show(BEHAV, Channel.NONE));
        put(c("statusmaxicons", "Máximo de ícones visíveis").fmt(Format.COUNT).off("Sistema").in(COLOR, ADV).all()
                .help("Usa o limite de overflow e o ViewModel da barra de status na One UI 9. Para aumentar o limite após mudar o valor, reinicie a System UI para recriar o ViewModel. O espaço disponível ainda limita quantos cabem.")
                .show(BEHAV, Channel.NONE));
        put(c("iconinkmode", "Cor dos ícones nas notificações").fmt(Format.CHOICE).in(COLOR, STD).all()
                .choice("0", "Adaptativa original", "Preto ou branco conforme o fundo, como atualmente")
                .choice("1", "Cor fixa personalizada", "Uma cor para todos os fundos")
                .choice("2", "Duas cores personalizadas", "Escolhe uma cor para fundo claro e outra para colorido")
                .help("Padrão preto/branco, cor única ou duas cores selecionadas para o fundo de cada notificação.")
                .show(BEHAV, Channel.NONE));
        put(c("iconfixedink", "Cor fixa nas notificações").fmt(Format.COLOR).in(COLOR, ADV).all()
                .help("Usada somente quando o modo de cor das notificações está fixo.").show(BEHAV, Channel.NONE));
        put(c("iconlightink", "Ícones sobre fundo claro").fmt(Format.COLOR).in(COLOR, ADV).all()
                .help("Usada para o material claro no modo de duas cores.").show(BEHAV, Channel.NONE));
        put(c("icondarkink", "Ícones sobre fundo colorido").fmt(Format.COLOR).in(COLOR, ADV).all()
                .help("Usada para o material escuro ou colorido no modo de duas cores.").show(BEHAV, Channel.NONE));
        put(c("statusinkmode", "Cor da barra de status").fmt(Format.CHOICE).in(COLOR, STD).all()
                .choice("0", "Adaptação Samsung", "Mantém a cor automática atual do sistema")
                .choice("1", "Cor fixa personalizada", "Uma cor para todos os fundos")
                .choice("2", "Duas cores personalizadas", "Cores independentes para fundo claro e escuro")
                .help("Conserva o controle nativo Samsung por padrão. As cores personalizadas dependem dos receptores de cor do firmware.")
                .show(BEHAV, Channel.NONE));
        put(c("statusfixedink", "Cor fixa da barra de status").fmt(Format.COLOR).in(COLOR, ADV).all()
                .help("Cor personalizada para relógio, bateria, sinal e notificações, quando os receptores Samsung permitem.")
                .show(BEHAV, Channel.NONE));
        put(c("statuslightink", "Barra de status sobre fundo claro").fmt(Format.COLOR).in(COLOR, ADV).all()
                .help("Cor dos indicadores no modo claro da barra superior.").show(BEHAV, Channel.NONE));
        put(c("statusdarkink", "Barra de status sobre fundo colorido").fmt(Format.COLOR).in(COLOR, ADV).all()
                .help("Cor dos indicadores no modo escuro da barra superior.").show(BEHAV, Channel.NONE));
        put(c("shadescaleveil", "Véu durante animações").fmt(Format.PERCENT_255)
                .in(COLOR, ADV).on(SH)
                .help("Véu de reserva enquanto um cartão da central é redimensionado.")
                .show(BEHAV, Channel.NONE));
        put(c("shadelocal", "Medir cada cartão").fmt(Format.TOGGLE).in(COLOR, ADV).on(SH)
                .help("Cada cartão mede o trecho do fundo atrás dele em vez da tela inteira.")
                .show(BEHAV, Channel.NONE));
        put(c("lockedshadetone", "Tom adaptativo sobre o bloqueio").fmt(Format.TOGGLE).in(COLOR, ADV).on(SH)
                .help("Com a central aberta sobre a tela de bloqueio, os cartões medem o papel de parede"
                        + " e usam o mesmo tom da central desbloqueada (véu, vidro claro, contorno e texto)."
                        + " O relógio, o cabeçalho e a Central de controle não mudam. Desligado, volta ao"
                        + " material nativo.")
                .show(BEHAV, Channel.NONE));

        // Comportamento
        put(c("popuplock", "Contraste estável").fmt(Format.TOGGLE).in(BEHAVIOR, ADV)
                .on(HU)
                .help("O tom do pop-up é decidido quando ele chega e só muda quando o fundo muda de"
                        + " verdade, confirmado por uma segunda leitura; a troca é suave. Desligado,"
                        + " cada leitura vale na hora.")
                .show(BEHAV, Channel.NONE));
        put(c("hupolicy", "Política perceptual").fmt(Format.TOGGLE).in(BEHAVIOR, ADV)
                .on(HU)
                .help("Experimental: depois do primeiro aspecto, o pop-up só muda o contraste quando o"
                        + " texto em uso fica ilegível sobre o novo fundo, com as regras da central:"
                        + " pequenas mudanças e lampejos são ignorados, perdas graves são confirmadas"
                        + " em 150 ms e moderadas em 450 ms. Desligado, vale o portão anterior.")
                .show(BEHAV, Channel.NONE));
        put(c("shadelightadapt", "Brilho do corpo nas revisões").fmt(Format.TOGGLE)
                .in(BEHAVIOR, ADV).on(SH)
                .help("Quando a central aberta muda de material, o brilho do corpo segue o novo"
                        + " fundo em vez do fundo da abertura. Desligado, mantém o peso da abertura.")
                .show(BEHAV, Channel.NONE));
        put(c("shadeinkprefer", "Preferir a tinta mais legível").fmt(Format.TOGGLE)
                .in(BEHAVIOR, ADV).on(SH)
                .help("Depois de uma revisão, se o texto em uso ficou no limite da legibilidade e a outra cor de"
                        + " texto é claramente mais legível no mesmo fundo, a central troca após 900 ms estáveis."
                        + " A escolha da abertura nunca é trocada assim. Desligado, mantém a histerese anterior.")
                .show(BEHAV, Channel.NONE));
        put(c("shadesample", "Cadência de detecção").fmt(Format.MS)
                .in(BEHAVIOR, ADV).on(SH)
                .help("Intervalo entre leituras do fundo com a central aberta. Menor detecta"
                        + " mudanças antes; as confirmações continuam iguais.")
                .show(BEHAV, Channel.NONE));
        put(c("orphandraw", "Tom certo desde o primeiro quadro").fmt(Format.TOGGLE)
                .in(BEHAVIOR, ADV).on(SH)
                .help("Linhas de grupos minimizados recebem o tom da central já no primeiro"
                        + " desenho.")
                .show(BEHAV, Channel.NONE));
        put(c("headergap", "Espaço acima do título").fmt(Format.DP).in(BEHAVIOR, ADV).all()
                .help("Espaço extra entre o cabeçalho e o título de notificações expandidas. 0"
                        + " é o espaçamento original.")
                .show(FAITH, Channel.HEADER_GAP));
        put(c("cardradius", "Raio dos cantos dos cartões").fmt(Format.DP).in(BEHAVIOR, ADV).all()
                .help("Define o arredondamento dos cantos das notificações; menor é mais reto. 0 mantém os"
                        + " cantos originais.")
                .show(BEHAV, Channel.NONE));
        put(c("cardminheight", "Altura mínima dos cartões").fmt(Format.DP).in(BEHAVIOR, ADV).all()
                .help("Dá às notificações curtas ao menos esta altura, para não virarem cápsula, e deixa"
                        + " o texto recolhido ocupar até 3 linhas. 0 mantém o layout original.")
                .show(BEHAV, Channel.NONE));
        put(c("shadefadecut", "Corte do desfoque ao sumir").fmt(Format.PERCENT_1)
                .in(BEHAVIOR, ADV).on(SH)
                .help("Abaixo desta opacidade o desfoque do cartão é removido de uma vez,"
                        + " evitando uma mancha branca ao fechar a central.")
                .show(BEHAV, Channel.NONE));
        put(c("shaderegionfade", "Fade contínuo da região refrativa").fmt(Format.TOGGLE)
                .in(BEHAVIOR, ADV).on(SH)
                .help("A região de um cartão refrativo acompanha a opacidade do cartão ao sumir, em vez de"
                        + " ficar inteira até o corte e desaparecer de uma vez; ao fechar a central, diminui com"
                        + " o blur do painel. Desligado, volta ao corte anterior.")
                .show(BEHAV, Channel.NONE));
        put(c("hufadecut", "Lente do pop-up na entrada").fmt(Format.CHOICE)
                .in(BEHAVIOR, ADV).on(HU)
                .choice("-1", "Igual à central", "Corte atual (shadefadecut)")
                .choice("0.25", "25 %", "Lente durante a maior parte do deslize")
                .choice("0.1", "10 %", "Lente durante a maior parte do deslize")
                .choice("0", "Desde o início", "Região inteira já no primeiro quadro")
                .help("Opacidade do pop-up a partir da qual a lente e o desfoque aparecem ao"
                        + " entrar e somem ao sair. Vale para o pop-up sobre apps."));
        put(c("kgwinblur", "Desfoque da janela no bloqueio parado").fmt(Format.TOGGLE)
                .in(BEHAVIOR, ADV).on(KG)
                .help("Permite as pequenas rampas de desfoque que um toque inicia no bloqueio"
                        + " parado.")
                .show(BEHAV, Channel.NONE));

        // Lente e movimento (faixa capturada do pop-up)
        put(c("livelens", "Faixa de lente no pop-up").fmt(Format.TOGGLE).in(MOTION, ADV).on(HU)
                .feature("lens")
                .hint("Refração capturada quando o fundo está parado")
                .help("No vidro padrão, o pop-up ganha uma faixa refratada na borda enquanto o"
                        + " fundo não se move.")
                .show(DIDACTIC, Channel.LENS));
        put(c("lens", "Curvatura da faixa").fmt(Format.PERCENT_1).in(MOTION, ADV).on(HU)
                .feature("lens")
                .help("Deslocamento da faixa de lente, em fração do bisel.")
                .show(FAITH, Channel.LENS));
        put(c("rimblur", "Desfoque da faixa").fmt(Format.PX).in(MOTION, ADV).on(HU)
                .help("Desfoque aplicado à faixa capturada da borda.")
                .show(DIDACTIC, Channel.NONE));
        put(c("lensmaxage", "Idade máxima da captura").fmt(Format.MS).in(MOTION, ADV).on(HU)
                .help("Uma captura mais antiga que isto não é usada na faixa de lente.")
                .show(BEHAV, Channel.NONE));
        put(c("lenssettle", "Espera após gesto").fmt(Format.MS).in(MOTION, ADV).on(HU)
                .help("Tempo sem a faixa de lente depois de um toque ou gesto.")
                .show(BEHAV, Channel.NONE));
        put(c("lenstransition", "Espera após transição").fmt(Format.MS).in(MOTION, ADV).on(HU)
                .help("Tempo extra depois de um gesto que pode abrir outro app.")
                .show(BEHAV, Channel.NONE));
        put(c("lensgate", "Ocultar a faixa em").fmt(Format.CHOICE).in(MOTION, ADV).on(HU)
                .choice("directional", "Gestos laterais", "Só movimentos horizontais e dois dedos")
                .choice("conservative", "Qualquer toque", "Mais seguro, some com mais frequência")
                .help("Quais toques escondem a faixa de lente para ela não atrasar o movimento.")
                .show(BEHAV, Channel.NONE));

        // Lente dinâmica · valores lidos ao compilar
        String restart = " Entra em vigor ao reiniciar o userspace.";
        put(c("sf.core", "Desfoque interno").fmt(Format.PX).in(LENS, ADV).on(HU)
                .help("Desfoque do miolo do pop-up dentro da lente; 0 desliga." + restart)
                .show(DIDACTIC, Channel.CORE_BLUR));
        put(c("sf.hublur", "Desfoque de toda a lente").fmt(Format.GAIN).in(LENS, ADV).on(HU)
                .help("Multiplica o desfoque extra do compositor em todo o pop-up; o desfoque"
                        + " básico continua ajustado em 'Desfoque sob a lente'." + restart));
        put(c("sf.hubodylens", "Refração difusa do miolo").fmt(Format.PERCENT_1).in(LENS, ADV).on(HU)
                .help("Curva o fundo em toda a superfície do pop-up, inclusive no miolo,"
                        + " independentemente da borda." + restart));
        put(c("sf.hurefract", "Refração de toda a lente").fmt(Format.GAIN).in(LENS, ADV).on(HU)
                .help("Multiplica a refração do centro e das bordas do pop-up; 1 mantém"
                        + " a intensidade original." + restart));
        put(c("sf.hubloom", "Contenção de brilho").fmt(Format.PLAIN).in(LENS, ADV).on(HU)
                .help("Reduz pontos muito claros no miolo do pop-up; 0 mantém o disco simples."
                        + restart)
                .show(DEVICE, Channel.NONE));
        put(c("sf.edgeblur", "Desfoque no contorno").fmt(Format.PX).in(LENS, ADV).on(HU)
                .help("Desfoque do pop-up já no contorno, numa curva única até o miolo, sem a faixa"
                        + " nítida perto da borda; 0 usa a curva anterior." + restart));
        put(c("sf.taps", "Amostras do pop-up").fmt(Format.COUNT).in(TECH, TEC).on(HU)
                .help("Amostras por pixel no desfoque interno. Mais custa mais GPU." + restart));
        put(c("sf.ramp", "Rampa do pop-up").fmt(Format.PLAIN).in(TECH, TEC).on(HU)
                .help("Profundidade, em biséis, até o desfoque interno completo." + restart));
        put(c("sf.kgcore", "Desfoque interno").fmt(Format.PX).in(LENS, ADV).on(KG)
                .help("Desfoque do miolo dos cartões do bloqueio." + restart)
                .show(DIDACTIC, Channel.CORE_BLUR));
        put(c("sf.kgblur", "Desfoque de toda a lente").fmt(Format.GAIN).in(LENS, ADV).on(KG)
                .help("Multiplica o desfoque extra do shader no cartão inteiro, mantendo"
                        + " separado o desfoque básico do bloqueio." + restart));
        put(c("sf.kgrefract", "Refração de toda a lente").fmt(Format.GAIN).in(LENS, ADV).on(KG)
                .help("Multiplica a refração do aro e do centro; para refratar o miolo,"
                        + " ative a largura da transição óptica." + restart));
        put(c("sf.kgedgeblur", "Desfoque no contorno").fmt(Format.PX).in(LENS, ADV).on(KG)
                .help("Desfoque da borda dos cartões do bloqueio. Igual ao teto do desfoque"
                        + " interno (padrão 48 px), o cartão inteiro tem o mesmo desfoque, sem uma"
                        + " faixa mais borrada no meio; 0 volta à borda nítida com o miolo mais"
                        + " desfocado." + restart));
        put(c("sf.kgsat", "Saturação").fmt(Format.GAIN).in(LENS, ADV).on(KG)
                .help("Vivacidade das cores através do vidro do bloqueio." + restart)
                .show(DIDACTIC, Channel.SATURATION));
        put(c("sf.kgcool", "Tom frio").fmt(Format.PERCENT_1).in(LENS, ADV).on(KG)
                .help("Leve tom azulado no vidro do bloqueio." + restart)
                .show(DIDACTIC, Channel.COOL));
        put(c("sf.kgline", "Contorno").fmt(Format.GAIN).in(LENS, ADV).on(KG)
                .help("Linha de contorno da lente no bloqueio." + restart)
                .show(DIDACTIC, Channel.RIM));
        put(c("sf.kgfixedrim", "Contorno fixo (comparação)").fmt(Format.TOGGLE).in(LENS, ADV).on(KG)
                .help("Ligado (padrão): mantém o contorno e os reflexos que dão relevo à lente."
                        + " Desligado: remove os três para diagnóstico e deixa o cartão visualmente plano."
                        + " Não altera os raios de desfoque." + restart));
        put(c("sf.kgrim", "Reflexo do aro").fmt(Format.GAIN).in(LENS, ADV).on(KG)
                .help("Reflexão no aro da lente do bloqueio. É diferente do contorno do vidro"
                        + " padrão." + restart)
                .show(DIDACTIC, Channel.GLINT));
        put(c("sf.kgspec", "Brilho especular").fmt(Format.PERCENT_1).in(LENS, ADV).on(KG)
                .help("Ponto de luz na borda do bloqueio." + restart)
                .show(DIDACTIC, Channel.GLINT));
        put(c("sf.kgglow", "Largura do brilho do aro").fmt(Format.GAIN).in(LENS, ADV).on(KG)
                .help("Largura do brilho em volta do aro." + restart)
                .show(DIDACTIC, Channel.RIM));
        put(c("sf.kgtilt", "Direção da luz").fmt(Format.DEGREES).in(LENS, ADV).on(KG)
                .help("Ângulo de onde vem a luz que ilumina a borda." + restart)
                .show(DIDACTIC, Channel.LIGHT_ANGLE));
        put(c("sf.kgflat", "Uniformidade").fmt(Format.PERCENT_1).in(LENS, ADV).on(KG)
                .help("Aproxima o brilho do fundo de um nível comum, deixando o vidro mais"
                        + " uniforme." + restart)
                .show(DIDACTIC, Channel.FLATTEN));
        put(c("sf.kglevel", "Nível da uniformidade").fmt(Format.PERCENT_1).in(LENS, ADV).on(KG)
                .help("Brilho-alvo usado pela uniformidade." + restart)
                .show(DIDACTIC, Channel.FLATTEN));
        put(c("sf.kgflatcap", "Limite da uniformidade").fmt(Format.PERCENT_1).in(TECH, TEC)
                .on(KG).help("Peso máximo da uniformidade." + restart)
                .show(DIDACTIC, Channel.FLATTEN));
        put(c("sf.kgtone", "Curva de destaque").fmt(Format.PERCENT_1).in(LENS, ADV).on(KG)
                .help("Realça as áreas claras através do vidro do bloqueio." + restart)
                .show(DIDACTIC, Channel.FLATTEN));
        put(c("sf.kgcoredim", "Escurecer o miolo").fmt(Format.PERCENT_1).in(LENS, ADV).on(KG)
                .help("Reduz o brilho no centro do cartão do bloqueio." + restart)
                .show(DIDACTIC, Channel.CORE_DIM));
        put(c("sf.kgcorecap", "Teto do desfoque interno").fmt(Format.PX).in(LENS, ADV).on(KG)
                .help("Raio máximo efetivo do desfoque interno do bloqueio." + restart));
        put(c("sf.kggradient", "Transição vidro-miolo").fmt(Format.PERCENT_1).in(TECH, TEC)
                .on(KG)
                .help("Transição contínua entre o vidro e o miolo; 0 usa a curva anterior."
                        + restart));
        put(c("sf.kgband", "Largura da transição óptica").fmt(Format.PERCENT_1).in(LENS, ADV)
                .on(KG)
                .help("Faixa, a partir do contorno, em que a refração e o desfoque crescem juntos"
                        + " (fração do raio do canto). 0 usa o modelo anterior; de 0 a cerca de 42%"
                        + " a faixa fica na largura mínima, só acima disso ela aumenta." + restart));
        put(c("sf.kgbodylens", "Refração difusa do miolo").fmt(Format.PERCENT_1).in(LENS, ADV).on(KG)
                .help("Curvatura suave do cartão inteiro: amplia o fundo de forma uniforme."
                        + restart));
        put(c("sf.kgblurexp", "Curva do desfoque na transição").fmt(Format.PLAIN).in(TECH, TEC)
                .on(KG)
                .help("Quanto o desfoque demora a crescer na transição. Maior: menos desfoque"
                        + " e borda mais nítida; menor: mais desfoque e texto mais legível." + restart));
        put(c("sf.kgtaps", "Amostras do bloqueio").fmt(Format.COUNT).in(TECH, TEC).on(KG)
                .help("Amostras por pixel no desfoque do bloqueio." + restart));
        put(c("sf.kgramp", "Rampa do bloqueio").fmt(Format.PLAIN).in(TECH, TEC).on(KG)
                .help("Profundidade até o desfoque interno completo no bloqueio." + restart));
        put(c("sf.shadecap", "Limite para texto claro (lente)").fmt(Format.PERCENT_1)
                .in(LENS, ADV).on(SH)
                .help("Mapa de tons da lente na central: brilho máximo sob texto claro."
                        + restart)
                .show(DIDACTIC, Channel.VEIL));
        put(c("sf.shadelift", "Limite para texto escuro (lente)").fmt(Format.PERCENT_1)
                .in(LENS, ADV).on(SH)
                .help("Mapa de tons da lente na central: brilho mínimo sob texto escuro."
                        + restart)
                .show(DIDACTIC, Channel.VEIL));
        String light = " Vem do fundo logo atrás do contorno: escuro não acende nada, claro entra mais"
                + " fundo. 0 desliga e volta ao desenho anterior." + restart;
        put(c("sf.hulight", "Luz pela borda").fmt(Format.PERCENT_1).in(LENS, ADV).on(HU)
                .help("Luz que entra pelo contorno do pop-up." + light)
                .show(DEVICE, Channel.NONE));
        String diffuse = " Acompanha a luminosidade do fundo junto à borda: fundo preto não acende nada."
                + " Cai suavemente até sumir no alcance, sem formar faixa.";
        put(c("sf.hudiffuse", "Difusão da borda").fmt(Format.PERCENT_1).in(LENS, ADV).on(HU)
                .help("Luz da borda do pop-up que se espalha para dentro do vidro, na mesma escala da difusão da central (cerca de 20% equivale ao padrão aprovado nela, de 10%), mais forte sobre fundos claros. Vale para o pop-up fora do bloqueio; sobre o bloqueio ele usa a difusão do bloqueio. Padrão aprovado: 35%; 0 volta à aparência sem difusão." + diffuse + restart)
                .show(DEVICE, Channel.NONE));
        put(c("sf.hudiffreach", "Alcance da difusão").fmt(Format.PX).in(LENS, ADV).on(HU)
                .help("Até onde, em pixels, a difusão da borda do pop-up entra no vidro; limitado a 0,9 do raio do canto. Padrão: 48 px." + restart)
                .show(DEVICE, Channel.NONE));
        put(c("sf.kglight", "Luz pela borda").fmt(Format.PERCENT_1).in(LENS, ADV).on(KG)
                .help("Luz que entra pelo contorno dos cartões do bloqueio." + light)
                .show(DEVICE, Channel.NONE));
        put(c("sf.kgdepth", "Alcance da luz dinâmica").fmt(Format.PX).in(LENS, ADV).on(KG)
                .help("Alcance máximo, em pixels, do véu fraco que entra pelo vidro do bloqueio."
                        + " A borda luminosa é concentrada em poucos pixels e mantém sua resposta"
                        + " dinâmica independentemente deste alcance. Em cada trecho, o brilho vem"
                        + " do fundo: áreas escuras continuam apagadas. Padrão: 16 px." + restart)
                .show(DEVICE, Channel.NONE));
        put(c("sf.kgdiffuse", "Difusão da borda").fmt(Format.PERCENT_1).in(LENS, ADV).on(KG)
                .help("Intensidade do véu que entra nos cartões do bloqueio, em fração da luz que entra pelo"
                        + " contorno. 18 % é a aparência aprovada; o alcance é o Alcance da luz dinâmica." + diffuse + restart)
                .show(DEVICE, Channel.NONE));
        put(c("sf.shadelight", "Luz pela borda (lente)").fmt(Format.PERCENT_1).in(LENS, ADV).on(SH)
                .help("Luz que entra pelo contorno dos cartões da central." + light)
                .show(DEVICE, Channel.NONE));
        put(c("sf.shadediffuse", "Difusão da borda (lente)").fmt(Format.PERCENT_1).in(LENS, ADV).on(SH)
                .help("Parte da luz da borda que se espalha para dentro dos cartões da central marcados pelo"
                        + " compositor (mapa de tons da lente). 0 mantém a aparência aprovada." + diffuse + restart)
                .show(DEVICE, Channel.NONE));
        put(c("sf.shadediffreach", "Alcance da difusão (lente)").fmt(Format.PX).in(LENS, ADV).on(SH)
                .help("Até onde, em pixels, a difusão do compositor entra nos cartões da central; limitado a 0,9"
                        + " do raio do canto. Padrão: 16 px." + restart)
                .show(DEVICE, Channel.NONE));
        // Central de controle: opt-in próprio e grupos por cena em SurfacesPage.
        // As chaves qs.* valem na hora; as sf.qs* ao reiniciar o userspace, como a lente dinâmica.
        // Retired: white films over dark backdrops and legacy disc/global alpha keys. Dedicated
        // state palettes replace those keys; old profiles still import/export unchanged.
        for (String[] k : new String[][] {
                {"qs.darkfill", "Véu sobre fundo colorido (descontinuado)"},
                {"qs.darkcolor", "Cor do véu escuro (descontinuado)"},
                {"qs.idle", "Disco desligado (descontinuado)"},
                {"qs.active", "Círculos ligados (descontinuado)"}})
            put(c(k[0], k[1]).fmt(Format.READONLY).in(QS, Tier.INTERNAL).on(SH)
                    .help("Preservado em perfis; sem efeito: cápsulas são vidro e os círculos ficam com as cores da Samsung."));
        put(c("qs.lightstyle", "Estilo antigo (descontinuado)").fmt(Format.READONLY)
                .in(QS, Tier.INTERNAL).on(SH).help("Preservado em perfis; ambos os valores usam tinta adaptativa."));
        put(c("qs.lightfill", "Tom sobre fundo claro").fmt(Format.PERCENT_1).in(QS, STD).on(SH)
                .hint("Escurece levemente as cápsulas sobre apps claros")
                .help("Quanto as cápsulas escurecem sobre apps claros, para os textos escuros terem"
                        + " contraste. Sobre fundos escuros ou coloridos elas ficam transparentes. Máximo 18%.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.lightcolor", "Cor do tom sobre fundo claro").fmt(Format.COLOR).in(QS, ADV).on(SH)
                .help("Cor do tom das cápsulas sobre apps claros.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.lightglassopacity", "Opacidade do vidro · fundo claro").fmt(Format.PERCENT_1).in(QS, STD).on(SH)
                .help("Deixa o interior de cada cápsula mais opaco, sem alterar a intensidade da borda. Zero preserva o atual vidro transparente. O filme claro pode alterar um pouco a luminosidade do interior.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.lightglasscolor", "Cor do vidro · fundo claro").fmt(Format.COLOR).in(QS, ADV).on(SH)
                .help("Cor RGBA do filme que ajusta a opacidade; o alpha desta cor combina com o controle de opacidade.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.lightoptics", "Iluminação da lente · fundo claro").fmt(Format.GAIN).in(QS, STD).on(SH)
                .help("Atenua separadamente a luz que entra pelas cápsulas sobre apps claros. Não muda o contorno branco nem a iluminação aprovada em fundos coloridos. O controle também afeta a região refratada pelo compositor.")
                .show(DEVICE, Channel.NONE));
        put(c("qs.tilelight", "Discos adaptativos no fundo claro").fmt(Format.TOGGLE).in(QS, STD).on(SH)
                .help("Personaliza o contraste das bolinhas dos controles sobre apps claros, sem tocar nas cápsulas e nos ícones sem disco.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.hideoffdiscs", "Discos desligados sem fundo").fmt(Format.TOGGLE).in(QS, STD).on(SH)
                .help("Padrão: remove o fundo e a borda dos pequenos controles desligados. O ícone permanece. "
                        + "Desligue esta opção para usar a cor e a opacidade configuradas para os discos desligados. "
                        + "Afeta somente discos associados a um controle identificado, não as cápsulas de Wi-Fi ou Bluetooth.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.tilelighton", "Disco ligado · fundo claro").fmt(Format.COLOR).in(QS, STD).on(SH)
                .help("Cor dos discos ligados sobre apps claros. Não muda o fundo colorido.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.tilelightoff", "Disco desligado · fundo claro").fmt(Format.COLOR).in(QS, STD).on(SH)
                .help("Cor dos discos desligados sobre apps claros.").show(BEHAV, Channel.NONE));
        put(c("qs.tilelightoffalpha", "Opacidade do disco desligado · claro").fmt(Format.PERCENT_1).in(QS, ADV).on(SH)
                .help("Intensidade da cor dos discos desligados, independente do vidro da cápsula.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.tilelightonink", "Ícone ligado · fundo claro").fmt(Format.COLOR).in(QS, ADV).on(SH)
                .help("Cor aplicada apenas a ícones monocromáticos vinculados a discos ligados.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.tilelightoffink", "Ícone desligado · fundo claro").fmt(Format.COLOR).in(QS, ADV).on(SH)
                .help("Cor aplicada apenas a ícones monocromáticos vinculados a discos desligados.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.tiledark", "Personalizar discos no fundo colorido").fmt(Format.TOGGLE).in(QS, ADV).on(SH)
                .help("Desligado por padrão: preserva a aparência aprovada nos fundos escuros e coloridos.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.tiledarkon", "Disco ligado · fundo colorido").fmt(Format.COLOR).in(QS, ADV).on(SH)
                .help("Cor do disco ligado no fundo escuro ou colorido.").show(BEHAV, Channel.NONE));
        put(c("qs.tiledarkoff", "Disco desligado · fundo colorido").fmt(Format.COLOR).in(QS, ADV).on(SH)
                .help("Cor do disco desligado no fundo escuro ou colorido.").show(BEHAV, Channel.NONE));
        put(c("qs.tiledarkoffalpha", "Opacidade do disco desligado · colorido").fmt(Format.PERCENT_1).in(QS, ADV).on(SH)
                .help("Intensidade da cor desligada no fundo escuro ou colorido.").show(BEHAV, Channel.NONE));
        put(c("qs.tiledarkonink", "Ícone ligado · fundo colorido").fmt(Format.COLOR).in(QS, ADV).on(SH)
                .help("Cor dos ícones monocromáticos ligados, se a personalização colorida estiver ativa.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.tiledarkoffink", "Ícone desligado · fundo colorido").fmt(Format.COLOR).in(QS, ADV).on(SH)
                .help("Cor dos ícones monocromáticos desligados, se a personalização colorida estiver ativa.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.darkrim", "Contorno sobre fundo colorido").fmt(Format.PERCENT_1).in(QS, STD).on(SH)
                .help("Intensidade da linha de luz em volta das cápsulas sobre fundos escuros ou"
                        + " coloridos.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.lightrim", "Contorno sobre fundo claro").fmt(Format.PERCENT_1).in(QS, STD).on(SH)
                .help("Intensidade da linha de luz em volta das cápsulas sobre apps claros.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.glint", "Reflexo extra das cápsulas").fmt(Format.PERCENT_1).in(QS, ADV).on(SH)
                .help("Reflexo especular secundário no canto superior esquerdo. Padrão 0: elimina a luz duplicada e mantém o contorno principal.")
                .show(DEVICE, Channel.NONE));
        put(c("qs.sliderlightcolor", "Preenchimento · brilho e volume · claro").fmt(Format.COLOR).in(QS, STD).on(SH)
                .help("Escolha cor e transparência do progresso dos sliders sobre fundos claros.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.sliderdarkcolor", "Preenchimento · brilho e volume · colorido").fmt(Format.COLOR).in(QS, ADV).on(SH)
                .help("Escolha cor e transparência do progresso dos sliders sobre fundos escuros e coloridos.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.outer", "Espessura do slider").fmt(Format.PERCENT_1).in(QS, STD).on(SH)
                .hint("Pílula inteira de brilho e volume")
                .help("Afina a pílula inteira dos sliders. O toque continua na área original da"
                        + " Samsung; 100% é o máximo, o espaço da grade não permite mais grossa.")
                .show(BEHAV, Channel.NONE));
        put(c("qs.track", "Trilho antigo (descontinuado)").fmt(Format.READONLY)
                .in(QS, Tier.INTERNAL).on(SH).help("Preservado em perfis, sem superfície desenhada."));
        put(c("qs.fill", "Espessura do preenchimento").fmt(Format.PERCENT_1).in(QS, STD).on(SH)
                .hint("Parte que se move ao arrastar")
                .help("Largura da parte branca que acompanha o dedo, dentro da cápsula de vidro; a"
                        + " mesma margem vale nas pontas. Perto do zero ela mantém essa espessura,"
                        + " arredondada na ponta de origem, e some em 0 %. O valor do brilho ou do"
                        + " volume não muda.")
                .show(BEHAV, Channel.NONE));
        put(c("sf.qslight", "Luz pela borda").fmt(Format.PLAIN).in(QS, ADV).on(SH).step(.05)
                .help("Ganho da luz do compositor nas bordas dos controles rápidos (0–2). Padrão"
                        + " 0,90 em Frosted e Clear." + restart)
                .show(DEVICE, Channel.NONE));
        put(c("sf.qslens", "Refração da borda").fmt(Format.PERCENT_1).in(QS, ADV).on(SH)
                .help("Refração do fundo junto ao contorno das cápsulas, mais forte na borda e"
                        + " sumindo para dentro; 0 desliga." + restart)
                .show(DEVICE, Channel.NONE));
        put(c("sf.qsbody", "Fundo refratado").fmt(Format.PERCENT_1).in(QS, ADV).on(SH)
                .help("Quanto do fundo refratado aparece no contorno. Alto pode formar um anel mais"
                        + " claro ou mais escuro que a cápsula." + restart)
                .show(DEVICE, Channel.NONE));
        put(c("sf.qsdepth", "Alcance da luz").fmt(Format.PX).in(QS, ADV).on(SH)
                .help("Quanto a luz de um fundo branco entra pelo contorno. Fundos mais escuros"
                        + " entram menos." + restart)
                .show(DEVICE, Channel.NONE));
        put(c("qs.edgeblur", "Desfoque da borda").fmt(Format.PX).in(QS, ADV).on(SH)
                .help("Desfoque do fundo que a lente dinâmica lê no contorno. Mais suaviza a luz e"
                        + " a refração; menos deixa a borda mais nítida.")
                .show(DEVICE, Channel.NONE));
        put(c("sf.debug", "Tinta de diagnóstico").fmt(Format.CHOICE).in(TECH, TEC).all()
                .choice("0", "Desligada", "Renderização normal, sem tinta diagnóstica")
                .choice("1", "Marcação magenta/ciano", "Identifica os programas reescritos pela lente")
                .choice("2", "Luminância da borda", "Mapa verde da luz local na borda do bloqueio")
                .choice("5", "Sonda de composição", "Alpha e programa codificados sobre o vidro")
                .help("0: desliga a tinta. 1: magenta/ciano para identificar os programas reescritos."
                        + " 2: mapa verde da luminância amostrada no contorno das notificações do bloqueio."
                        + " 5: o vidro mostra, em ladrilhos de 8 px, quanto do fundo cada desenho deixa passar"
                        + " e qual programa o desenha (docs/clear-glass/HU_ALPHA_PROBE.md)."
                        + " Só para diagnóstico." + restart));

        // Técnico
        put(c("backdrop", "Origem do fundo").fmt(Format.CHOICE).in(TECH, TEC).all()
                .choice("auto", "Automática", "Vidro padrão sem captura")
                .choice("hybrid", "Híbrida", "Captura só a faixa da borda")
                .choice("capture", "Captura completa", "Pode atrasar atrás do movimento")
                .choice("grid", "Grade de teste", "Textura sintética numerada")
                .choice("off", "Sem amostragem", "Somente o desfoque do sistema")
                .help("De onde vem a imagem que o vidro refrata fora da lente dinâmica."));
        put(c("liveblur", "Vidro padrão").fmt(Format.TOGGLE).in(TECH, TEC).all()
                .help("Material desenhado pelo módulo sem root. Desligado, usa a captura."));
        put(c("profile", "Modelo de refração").fmt(Format.CHOICE).in(TECH, TEC).on(HU)
                .choice("lens", "Lente suave", "Inclinação limitada, sem dobras")
                .choice("snell", "Física", "Modelo de Snell com índice de refração")
                .help("Modelo usado na faixa capturada e na captura completa."));
        put(c("refract", "Multiplicador físico").fmt(Format.GAIN).in(TECH, TEC).on(HU)
                .help("Multiplica o deslocamento do modelo físico."));
        put(c("ior", "Índice de refração").fmt(Format.PLAIN).in(TECH, TEC).on(HU)
                .help("Índice óptico do modelo físico. Vidro comum fica perto de 1,5."));
        put(c("disp", "Dispersão de cor").fmt(Format.PERCENT_1).in(TECH, TEC).on(HU)
                .help("Diferença de deslocamento entre vermelho e azul."));
        put(c("rimhz", "Frequência da faixa").fmt(Format.HZ).in(TECH, TEC).on(HU)
                .help("Capturas por segundo da faixa de lente."));
        put(c("blur", "Desfoque da captura").fmt(Format.PX).in(TECH, TEC).all()
                .help("Desfoque sobre a captura completa; 0 mantém a amostra nítida."));
        put(c("sat", "Saturação da captura").fmt(Format.GAIN).in(TECH, TEC).all()
                .help("Saturação do fundo capturado.")
                .show(FAITH, Channel.SATURATION));
        put(c("hz", "Frequência de captura").fmt(Format.HZ).in(TECH, TEC).on(HU)
                .help("Capturas por segundo do pop-up no modo de captura."));
        put(c("hzkg", "Frequência no bloqueio").fmt(Format.HZ).in(TECH, TEC).on(KG)
                .help("Capturas por segundo no bloqueio, quando necessárias."));
        put(c("tint", "Véu da captura").fmt(Format.PERCENT_255).in(TECH, TEC).all()
                .auto("Automático").help("Opacidade do véu sobre a captura."));
        put(c("semcurve", "Curva de cor do sistema").fmt(Format.CHOICE).in(TECH, TEC).all()
                .choice("auto", "Automática", "Neutra sob a lente, herdada nos demais")
                .choice("none", "Nenhuma", "")
                .choice("spatial", "Espacial", "Falhou em alguns firmwares")
                .choice("dim", "Escurecida", "")
                .choice("ultra", "Ultra", "")
                .help("Curva aplicada pelo desfoque do sistema. Alguns firmwares não a"
                        + " desenham."));
        put(c("semshape", "Forma da região").fmt(Format.CHOICE).in(TECH, TEC).all()
                .choice("auto", "Automática", "")
                .choice("single", "Raio único", "")
                .choice("path", "Contorno", "")
                .choice("four", "Quatro cantos", "")
                .choice("none", "Sem forma", "")
                .help("Geometria da região de desfoque do sistema."));
        put(c("kgblurpath", "Desfoque do bloqueio com a lente").fmt(Format.CHOICE)
                .in(TECH, TEC).on(KG)
                .choice("1", "No cartão", "Acompanha o cartão durante gestos")
                .choice("0", "Na view", "Caminho antigo; pode atrasar")
                .help("Onde o desfoque do bloqueio é desenhado com a lente dinâmica."));
        put(c("shadeblurpath", "Desfoque da central").fmt(Format.CHOICE).in(TECH, TEC).on(SH)
                .choice("1", "No cartão", "Segue o esmaecimento do cartão")
                .choice("0", "Na view", "Caminho antigo; pode deixar rastro")
                .help("Onde o desfoque dos cartões da central é desenhado."));
        put(c("hublurpath", "Desfoque do pop-up com a lente").fmt(Format.CHOICE).in(TECH, TEC).on(HU)
                .choice("0", "Na view (Samsung)", "Região do sistema; padrão atual")
                .choice("1", "No cartão", "Alpha da região controlado pelo módulo")
                .help("Onde o desfoque do pop-up é desenhado com a lente dinâmica. Comparação do"
                        + " fundo residual; vale para pop-ups novos."));
        put(c("perf", "Medir tempo dos ganchos").fmt(Format.TOGGLE).in(TECH, TEC).all()
                .help("Registra no log o tempo gasto pelo módulo. Tem custo; use só para"
                        + " diagnóstico."));
        put(c("trace", "Registro detalhado de janelas").fmt(Format.TOGGLE).in(TECH, TEC).all()
                .help("Registra a árvore de views e janelas. Gera muito log."));
        put(c("edgepremul", "Borda aditiva (compatibilidade P3)").fmt(Format.COUNT)
                .in(TECH, Tier.INTERNAL).all()
                .help("Padrão 3: composição aditiva e 1,5x RGB da luz; 0: restaura original; 1: alpha normal; 2: soma de luz; 4: soma com 1,4x RGB."));

        // State the app shows elsewhere; never an editable row.
        put(c("sfrefract", "Lente dinâmica").fmt(Format.READONLY).in(TECH, Tier.INTERNAL)
                .all().help("Ligada pelo próprio injetor depois de carregar a biblioteca."));
        put(c("sf.optics", "Versão óptica anunciada").fmt(Format.READONLY)
                .in(TECH, Tier.INTERNAL).all()
                .help("Marcador gravado pela biblioteca. Não prova que a lente está ativa."));
        put(c("sf.norewrite", "Modo de reescrita").fmt(Format.READONLY)
                .in(TECH, Tier.INTERNAL).all()
                .help("Definida pelo reinício: ativar a lente limpa este valor; o modo de"
                        + " coleta o liga."));
        put(c("sf.clear", "Modos Clear Glass compilados").fmt(Format.READONLY)
                .in(TECH, Tier.INTERNAL).all()
                .help("Marcador gravado pela biblioteca. Ausente significa desconhecido; não prova que um cartão foi desenhado com Clear Glass."));

        // Material do vidro: os seletores ficam internos (a escolha é feita na Início) e os
        // parâmetros Clear aparecem só quando o material do ambiente é Clear (GlassMaterial).
        put(c("sf.huclear", "Material do vidro").fmt(Format.CHOICE).in(TECH, Tier.INTERNAL).on(HU)
                .choice("0", "Fosco", "Aparência original")
                .choice("1", "Transparente (estilo iOS)", "Exige reiniciar o userspace")
                .choice("2", "Por cartão (avançado)", "Definido fora do app")
                .help("Material usado nos pop-ups. A escolha é feita na Início."));
        put(c("sf.kgclear", "Material do vidro").fmt(Format.CHOICE).in(TECH, Tier.INTERNAL).on(KG)
                .choice("0", "Fosco", "Aparência original")
                .choice("1", "Transparente (estilo iOS)", "Exige reiniciar o userspace")
                .choice("2", "Por cartão (avançado)", "Definido fora do app")
                .help("Material usado nos cartões da tela de bloqueio. A escolha é feita na Início."));
        put(c("sf.hcfold", "Menisco").fmt(Format.GAIN).in(EDGES, STD).on(HU).step(.05)
                .help("Intensidade da borda curva e comprimida do vidro nos pop-ups." + restart));
        put(c("sf.hcband", "Largura da borda curva").fmt(Format.PERCENT_1).in(EDGES, ADV).on(HU)
                .help("Quanto a borda curva avança para dentro dos pop-ups, em fração do raio do canto." + restart));
        put(c("sf.hcamp", "Curvatura sem menisco").fmt(Format.PERCENT_1).in(EDGES, ADV).on(HU)
                .help("Curvatura da borda dos pop-ups com o menisco desligado. Só funciona com o menisco desligado." + restart));
        put(c("sf.hcbody", "Ampliação do corpo").fmt(Format.PERCENT_1).in(EDGES, ADV).on(HU)
                .help("Amplia o fundo de modo uniforme em todo o pop-up." + restart));
        put(c("sf.hcbody2", "Abaulamento do centro").fmt(Format.PERCENT_1).in(EDGES, ADV).on(HU)
                .help("Abaulamento extra no centro dos pop-ups. Deixe em 0 para um centro plano." + restart));
        put(c("sf.hcedge", "Desfoque da borda externa").fmt(Format.PX).in(GLASS, STD).on(HU).step(1)
                .help("Desfoque no contorno externo dos pop-ups." + restart));
        put(c("sf.hccore", "Desfoque do centro").fmt(Format.PX).in(GLASS, STD).on(HU).step(1)
                .help("Desfoque no centro dos pop-ups." + restart));
        // Central desbloqueada refrativa (optics 27-29): grupo Refração da central (R3); os
        // diagnósticos (shaderefractdiag, sf.srdiag) seguem técnicos.
        put(c("shaderefract", "Refração dos cartões").fmt(Format.TOGGLE).in(EDGES, ADV).on(SH)
                .help("Os cartões da central desbloqueada refratam o fundo pelo compositor. Ao vivo; só entra em"
                        + " vigor com o Material refrativo do compositor compilado (sf.clear sr:1)."));
        put(c("shaderefractradius", "Blur da região refrativa").fmt(Format.PX).in(GLASS, ADV).on(SH).step(1)
                .help("Blur que a região de cada cartão refrativo pede ao compositor. 0: automático (no filtro"
                        + " nativo, 10 px sobre o blur do painel; no de disco, 12 px). Abaixo de 10 px o compositor"
                        + " mistura a imagem nítida e a refração não é aplicada."));
        put(c("shaderefractdiag", "Diagnóstico da refração").fmt(Format.TOGGLE).in(TECH, TEC).on(SH)
                .help("Diagnóstico reversível: os cartões refrativos mostram a banda (vermelho), a grade da"
                        + " textura amostrada (verde) e o deslocamento (azul). Desligue após a verificação."));
        put(c("sf.shaderefract", "Material refrativo do compositor").fmt(Format.CHOICE).in(EDGES, ADV).on(SH)
                .choice("0", "Desligado", "Central como antes")
                .choice("1", "Ligado", "Exige reiniciar o userspace")
                .help("Compila o material refrativo da central desbloqueada." + restart));
        put(c("sf.srband", "Largura da banda refrativa").fmt(Format.PERCENT_1).in(EDGES, ADV).on(SH)
                .help("Quanto a refração da borda avança para dentro dos cartões da central." + restart));
        put(c("sf.sramp", "Intensidade da refração da borda").fmt(Format.PERCENT_1).in(EDGES, ADV).on(SH)
                .help("Deslocamento do fundo na borda dos cartões da central." + restart));
        put(c("sf.srbody", "Refração do corpo").fmt(Format.PERCENT_1).in(EDGES, ADV).on(SH)
                .help("Ampliação discreta do fundo em todo o cartão da central." + restart));
        put(c("sf.sredge", "Blur adicional da borda").fmt(Format.PX).in(GLASS, ADV).on(SH).step(1)
                .help("Desfoque adicional no contorno dos cartões refrativos. Só atua no filtro de disco." + restart));
        put(c("sf.srcore", "Blur adicional do miolo").fmt(Format.PX).in(GLASS, ADV).on(SH).step(1)
                .help("Desfoque adicional no centro dos cartões refrativos. Só atua no filtro de disco." + restart));
        put(c("sf.srdim", "Continuidade do corpo com o painel").fmt(Format.PERCENT_1).in(COLOR, ADV).on(SH)
                .help("Escurecimento do corpo aplicado só enquanto o painel está escurecido (paneldim, aprovado 0,17);"
                        + " referência 0,08." + restart));
        put(c("sf.srlight", "Luz adicional do compositor").fmt(Format.GAIN).in(EDGES, ADV).on(SH).step(.05)
                .help("Luz de borda desenhada pelo compositor nos cartões refrativos; 0 deixa só a do módulo." + restart));
        put(c("sf.srfilter", "Filtragem nativa/disco").fmt(Format.CHOICE).in(GLASS, ADV).on(SH)
                .choice("0", "Nativa", "Uma leitura do blur do próprio painel")
                .choice("1", "Disco (A2)", "B-spline e disco de 32 amostras")
                .help("Como o compositor filtra o fundo refratado dos cartões da central." + restart));
        put(c("sf.srlong", "Intensidade relativa nas bordas longas").fmt(Format.GAIN).in(EDGES, ADV).on(SH).step(.1)
                .help("Quanto as bordas retas longas dos cartões refratam em relação às extremidades; 1 mantém o campo anterior." + restart));
        put(c("sf.srrim", "Luz de borda da cor amostrada").fmt(Format.GAIN).in(EDGES, ADV).on(SH).step(.05)
                .help("Luz de borda tirada da cor que o vidro mostra; substitui a difusão do módulo nos cartões refratados. Só no filtro nativo; 0 desliga." + restart));
        put(c("sf.srdisp", "Dispersão cromática da borda").fmt(Format.PERCENT_1).in(EDGES, ADV).on(SH).step(.01)
                .help("Dispersão espectral de 7 amostras (React Bits) apenas na borda curva dos cartões refratados (filtro nativo); 0 desliga." + restart));
        put(c("sf.srglint", "Reflexo sensível à cor").fmt(Format.GAIN).in(EDGES, ADV).on(SH).step(.05)
                .help("Realce de borda proporcional à cor e luminância do fundo (fórmula LiquidDroid); fica discreto no preto e não estoura no branco. Só no filtro nativo; 0 desliga." + restart));
        put(c("sf.srlip", "Contorno externo adaptativo").fmt(Format.GAIN).in(EDGES, ADV).on(SH).step(.05)
                .help("Contorno fino quadrático (~2 px, fórmula React Bits) que fica zero no preto OLED e acende na cor do fundo onde há luz cruzando a borda. Só no filtro nativo; 0 desliga." + restart));
        put(c("sf.srgleam", "Brilho angular de borda").fmt(Format.GAIN).in(EDGES, ADV).on(SH).step(.05)
                .help("Brilho direcional de duas bandas (cones 80°/52°, fórmula React Bits) nos cantos iluminados dos cartões refratados. Só no filtro nativo; 0 desliga." + restart));
        put(c("sf.srclear", "Clear Glass do bloqueio na central").fmt(Format.CHOICE).in(GLASS, ADV).on(SH)
                .choice("0", "Desligado", "Usa o caminho próprio da central")
                .choice("1", "Igual ao bloqueio", "Reutiliza exatamente o menisco, blur e material do bloqueio")
                .help("Roteia os cartões da central desbloqueada pelo mesmo shader oulg_clear1 das notificações da tela de bloqueio." + restart));
        put(c("sf.qsclear", "Clear Glass do bloqueio nos controles").fmt(Format.CHOICE).in(QS, ADV).on(SH)
                .choice("0", "Desligado", "Mantém o brilho de borda padrão das cápsulas")
                .choice("1", "Igual ao bloqueio", "Reutiliza exatamente o menisco, blur e material do bloqueio")
                .help("Roteia as cápsulas e controles rápidos (perfil 3) pelo mesmo shader oulg_clear1 das notificações da tela de bloqueio." + restart));
        put(c("sf.kcpool", "Acúmulo de luz na borda oposta (Clear Glass)").fmt(Format.GAIN).in(EDGES, ADV).on(KG, SH).step(.05)
                .help("Acúmulo de luz na borda oposta à fonte + reflexo suave (fórmula Vaso) nos cartões Clear Glass; 0 desliga." + restart));
        put(c("sf.srpool", "Acúmulo de luz na borda oposta").fmt(Format.GAIN).in(EDGES, ADV).on(SH).step(.05)
                .help("Acúmulo de luz na borda oposta à fonte + reflexo suave (fórmula Vaso) nos cartões refratados da central (só filtro nativo); 0 desliga." + restart));
        put(c("sf.kctint", "Borda tingida pela própria cor").fmt(Format.GAIN).in(EDGES, ADV).on(KG, SH).step(.05)
                .help("Luz de borda tingida pela própria cor do vidro (fórmula Glass.control) nos cartões Clear Glass; 0 desliga." + restart));
        put(c("sf.kchair", "Contorno escuro lateral fino").fmt(Format.GAIN).in(EDGES, ADV).on(KG, SH).step(.05)
                .help("Contorno externo escuro fino apenas nas laterais verticais (fórmula Glass.control) nos cartões Clear Glass; 0 desliga." + restart));
        put(c("sf.kcwrap", "Envolvimento de luz externa na borda").fmt(Format.PERCENT_1).in(EDGES, ADV).on(KG, SH).step(.05)
                .help("Envolvimento suave de luz externa logo dentro da borda (fórmula Glass.control); limitado pela borda do buffer do SurfaceFlinger; 0 desliga." + restart));
        put(c("sf.srdiag", "Diagnóstico compilado").fmt(Format.CHOICE).in(TECH, TEC).on(SH)
                .choice("0", "Ausente", "Nenhum programa contém o diagnóstico")
                .choice("1", "Compilado", "O diagnóstico da refração pode ser ligado")
                .help("Se o compositor compila a visualização diagnóstica da refração. Ausente, nenhuma tag a desenha." + restart));
        // PR 235 R5 (sfhook/struct.h): structure suppression on the shade panel's blur, which the cards read.
        put(c("sf.srstruct", "Supressão de estruturas no blur").fmt(Format.PERCENT_1).in(GLASS, STD).on(SH).step(.05)
                .help("Onde o blur ainda deixa reconhecível uma estrutura grande de alto contraste (um relógio,"
                        + " faixas), o brilho vai para a média de um contexto amplo, na mesma proporção no núcleo e nas"
                        + " bordas; as cores ficam onde estão e o raio do painel não muda. 0 desliga (compositor idêntico"
                        + " ao anterior). Referência 0,6." + restart));
        put(c("sf.srstructreach", "Alcance da supressão").fmt(Format.PX).in(GLASS, ADV).on(SH).step(1)
                .help("Raio do anel do meio do contexto (os outros ficam na metade e no dobro); maior alcança"
                        + " estruturas maiores. Referência 96 px." + restart));
        put(c("sf.srstructlo", "Limiar da supressão").fmt(Format.PLAIN).in(GLASS, ADV).on(SH).step(.01)
                .help("Contraste relativo do pixel com o contexto a partir do qual a supressão é plena; abaixo"
                        + " ela diminui até zero numa área uniforme. Referência 0,08." + restart));
        put(c("sf.srstructtaps", "Amostras da supressão").fmt(Format.CHOICE).in(GLASS, ADV).on(SH)
                .choice("4", "4", "Menor custo, mais padrão fixo")
                .choice("6", "6", "Intermediário")
                .choice("8", "8", "Referência: 9 leituras por pixel")
                .choice("12", "12", "13 leituras por pixel")
                .help("Leituras extras da textura por pixel coberto pela central." + restart));
        put(c("sf.srstructdiag", "Diagnóstico da supressão").fmt(Format.CHOICE).in(TECH, TEC).on(SH)
                .choice("0", "Ausente", "Nenhum programa contém o diagnóstico")
                .choice("1", "Compilado", "Vermelho = peso da supressão; azul = painel identificado")
                .help("Mostra onde a supressão age e se o painel foi reconhecido pelo compositor. Desligue após a verificação." + restart));
        put(c("shadecardradius", "Blur próprio dos cartões").fmt(Format.PX).auto("Igual ao painel").in(GLASS, ADV).on(SH).step(1)
                .help("Com a supressão de estruturas compilada, o raio de blur que cada cartão refrativo pede ao"
                        + " compositor. O cartão desfoca de novo a imagem já desfocada do painel: igual ao painel dá"
                        + " cerca de 1,4× o desfoque do painel; 10 px fica mais perto do painel. Ao vivo."));
        put(c("shadestructpanel", "Supressão também no painel").fmt(Format.TOGGLE).in(GLASS, ADV).on(SH)
                .help("Com a supressão compilada (sf.clear st:1), o blur do painel da central de notificações também"
                        + " a recebe, com o Quick Settings recolhido; os cartões mostram o painel já tratado. Ao vivo;"
                        + " desligado, a supressão não atua."));
        put(c("sf.hcblurexp", "Transição do desfoque").fmt(Format.PLAIN).in(GLASS, ADV).on(HU).step(.05)
                .help("Com que rapidez o desfoque do pop-up sobe do contorno ao centro." + restart));
        put(c("sf.hcadapt", "Desfoque adaptativo").fmt(Format.PERCENT_1).in(GLASS, STD).on(HU).step(.05)
                .help("Aumenta o desfoque de formas grandes atrás dos pop-ups; usa mais GPU." + restart));
        put(c("sf.hckernel", "Método do desfoque adaptativo").fmt(Format.CHOICE).in(GLASS, ADV).on(HU)
                .choice("0", "Original", "Discos de referência, aprovados até a versão 0.30")
                .choice("1", "Gaussiano aninhado", "Menos estrutura de texto e menos espalhamento de brancos")
                .choice("2", "Gaussiano aninhado suave", "Preserva mais formas grandes do fundo")
                .choice("3", "Gaussiano aninhado forte", "Remove mais estrutura; formas grandes ficam mais suaves")
                .help("Compara o método de desfoque dos pop-ups sem mudar o raio. Só age com o desfoque adaptativo ligado." + restart));
        put(c("sf.hcsat", "Saturação do vidro").fmt(Format.PERCENT_1).in(COLOR, STD).on(HU)
                .help("Intensidade das cores do fundo visto através dos pop-ups." + restart));
        put(c("sf.hcscrim", "Escurecimento nas áreas escuras").fmt(Format.PERCENT_1).in(COLOR, ADV).on(HU)
                .help("Escurece o vidro do pop-up sobre as partes escuras do fundo." + restart));
        put(c("sf.hcscrimmax", "Escurecimento nas áreas claras").fmt(Format.PERCENT_1).in(COLOR, ADV).on(HU)
                .help("Escurece o vidro do pop-up sobre as partes claras do fundo." + restart));
        put(c("sf.hclift", "Clareamento").fmt(Format.PLAIN).in(COLOR, STD).on(HU).step(.05)
                .help("Clareia o vidro do pop-up sem alterar a refração. Valores altos podem reduzir o contraste do texto." + restart));
        put(c("sf.hchlneutral", "Neutralidade dos realces").fmt(Format.PERCENT_1).in(COLOR, STD).on(HU)
                .help("Leva ao cinza neutro os brancos tingidos pela cor desfocada em volta (texto, relógio),"
                        + " sem mudar a luminância nem as áreas de cor uniforme. 0 desliga; a força é linear."
                        + " Exige o desfoque adaptativo." + restart));
        put(c("sf.hcdisp", "Dispersão cromática da borda").fmt(Format.PERCENT_1).in(COLOR, ADV).on(HU).step(.01)
                .help("Separação RGB apenas na borda curva do Clear Glass nos pop-ups; 0 desliga." + restart));
        put(c("sf.hcneutral", "Neutralização antiga (legado)").fmt(Format.PERCENT_1).in(COLOR, ADV).on(HU)
                .help("Curva anterior: age só em pixels quase brancos de baixa cromaticidade e também"
                        + " acinzenta áreas pastel uniformes. Mantida por compatibilidade; prefira Neutralidade dos realces." + restart));
        put(c("sf.kcfold", "Menisco").fmt(Format.GAIN).in(EDGES, STD).on(KG).step(.05)
                .help("Intensidade da borda curva nos cartões da tela de bloqueio." + restart));
        put(c("sf.kcband", "Largura da borda curva").fmt(Format.PERCENT_1).in(EDGES, ADV).on(KG)
                .help("Quanto a borda curva avança para dentro dos cartões da tela de bloqueio, em fração do raio do canto." + restart));
        put(c("sf.kcamp", "Curvatura sem menisco").fmt(Format.PERCENT_1).in(EDGES, ADV).on(KG)
                .help("Curvatura da borda dos cartões da tela de bloqueio com o menisco desligado. Só funciona com o menisco desligado." + restart));
        put(c("sf.kcbody", "Ampliação do corpo").fmt(Format.PERCENT_1).in(EDGES, ADV).on(KG)
                .help("Amplia o fundo de modo uniforme em todo o cartão da tela de bloqueio." + restart));
        put(c("sf.kcbody2", "Abaulamento do centro").fmt(Format.PERCENT_1).in(EDGES, ADV).on(KG)
                .help("Abaulamento extra no centro dos cartões da tela de bloqueio. Deixe em 0 para um centro plano." + restart));
        put(c("sf.kcedge", "Desfoque da borda externa").fmt(Format.PX).in(GLASS, STD).on(KG).step(1)
                .help("Desfoque no contorno externo dos cartões da tela de bloqueio." + restart));
        put(c("sf.kccore", "Desfoque do centro").fmt(Format.PX).in(GLASS, STD).on(KG).step(1)
                .help("Desfoque no centro dos cartões da tela de bloqueio." + restart));
        put(c("sf.kcblurexp", "Transição do desfoque").fmt(Format.PLAIN).in(GLASS, ADV).on(KG).step(.05)
                .help("Com que rapidez o desfoque da tela de bloqueio sobe do contorno ao centro." + restart));
        put(c("sf.kcsat", "Saturação do vidro").fmt(Format.PERCENT_1).in(COLOR, STD).on(KG)
                .help("Intensidade das cores do fundo visto através dos cartões da tela de bloqueio." + restart));
        put(c("sf.kclift", "Clareamento").fmt(Format.PLAIN).in(COLOR, STD).on(KG).step(.05)
                .help("Clareia o vidro na tela de bloqueio; valores altos podem reduzir o contraste do texto." + restart));
        put(c("sf.kcveil", "Véu de nivelamento").fmt(Format.PERCENT_1).in(COLOR, ADV).on(KG)
                .help("Puxa o vidro da tela de bloqueio para o nível do véu: clareia fundos escuros e escurece fundos claros." + restart));
        put(c("sf.kclevel", "Nível do véu").fmt(Format.PERCENT_1).in(COLOR, ADV).on(KG)
                .help("Brilho para o qual o véu puxa o vidro da tela de bloqueio. Só age com o véu acima de 0." + restart));
        put(c("sf.kcdim", "Escurecimento do vidro").fmt(Format.PERCENT_1).in(COLOR, ADV).on(KG)
                .help("Escurece o vidro da tela de bloqueio por igual." + restart));
        put(c("sf.kcknee", "Compressão de realces").fmt(Format.PERCENT_1).in(COLOR, ADV).on(KG)
                .help("Suaviza as áreas mais claras atrás dos cartões da tela de bloqueio." + restart));
        put(c("sf.kccool", "Tom frio do vidro").fmt(Format.PERCENT_1).in(COLOR, ADV).on(KG)
                .help("Dá um tom frio, azulado, ao vidro da tela de bloqueio sem mudar o brilho." + restart));
        put(c("sf.kcdisp", "Dispersão cromática da borda").fmt(Format.PERCENT_1).in(COLOR, ADV).on(KG).step(.01)
                .help("Separação RGB apenas na borda curva do Clear Glass na tela de bloqueio; 0 desliga." + restart));
        // Energia: só em Configurações › Energia (ui/EnergySection); nunca em Superfícies, Busca ou Técnico.
        put(c("energymode", "Suspender o vidro com bateria baixa").fmt(Format.CHOICE).in(ENERGY, STD).all()
                .help("Nunca: o vidro não muda com a bateria. Abaixo do limite: nas superfícies escolhidas, o visual nativo da Samsung volta enquanto a bateria estiver baixa.")
                .choice("0", "Nunca", "O vidro nunca é suspenso pela bateria")
                .choice("1", "Abaixo do limite", "Suspende o vidro nas superfícies escolhidas com bateria baixa"));
        put(c("energythreshold", "Limite de bateria").fmt(Format.PLAIN).in(ENERGY, STD).all()
                .help("O vidro é suspenso quando a bateria chega a esse nível ou fica abaixo dele."));
        put(c("energyhysteresis", "Retomar acima do limite em").fmt(Format.PLAIN).in(ENERGY, STD).all()
                .help("O vidro só volta quando a bateria passa do limite por esta margem, para não alternar sem parar."));
        put(c("energycharging", "Manter o vidro carregando").fmt(Format.TOGGLE).in(ENERGY, STD).all()
                .help("Enquanto o aparelho carrega, o vidro continua ativo mesmo com bateria baixa."));
        put(c("energysurfaces", "Superfícies afetadas").fmt(Format.PLAIN).in(ENERGY, STD).all()
                .help("Quais superfícies voltam ao visual nativo quando a política suspende o vidro."));
        put(c("energysaver", "Seguir a Economia de bateria").fmt(Format.TOGGLE).in(ENERGY, STD).all()
                .help("Desligado por padrão: o vidro continua igual com a Economia de bateria. Ligue para suspender o vidro enquanto ela estiver ativa."));
        // InstallerX: só na página do diálogo de operação (ui/InstallerXSheet). Parâmetros próprios;
        // nenhum é lido por outra superfície.
        put(c("ix.dim", "Escurecimento atrás do diálogo").fmt(Format.PERCENT_1).in(IX, STD).all().step(.01)
                .help("Quanto o sistema escurece a tela atrás do diálogo: 0 nenhum, máximo preto. Substitui o valor pedido pelo app. Ao vivo, a cada diálogo."));
        put(c("ix.tint", "Película escura da superfície").fmt(Format.PERCENT_255).in(IX, STD).all().step(1)
                .help("Opacidade da cor própria do diálogo sobre o vidro. Menos deixa passar mais do fundo; nenhum branco é adicionado. Ao vivo."));
        put(c("ix.blur", "Blur do cartão").fmt(Format.PX).in(IX, STD).all().step(1)
                .help("Desfoque dentro do cartão, com a lente do compositor ligada. Independe do blur externo; nunca fica abaixo de 10 px, onde o compositor deixa de refratar. Ao vivo."));
        put(c("ix.outblur", "Blur externo").fmt(Format.PX).in(IX, STD).all().step(1)
                .help("Desfoque em toda a tela fora do cartão, desenhado pelo próprio diálogo (independente do blur do cartão e do blur de janelas do sistema). 0 mantém o que o próprio app pedir, se pedir. Ao vivo, a cada diálogo."));
        put(c("sf.ix", "Lente do compositor").fmt(Format.CHOICE).in(IX, STD).all()
                .choice("0", "Desligada", "Diálogo como antes (borda refrativa)")
                .choice("1", "Ligada", "Lente na superfície inteira; exige reiniciar o userspace")
                .help("Compila a lente própria do diálogo: refração em toda a superfície, não só na borda." + restart));
        put(c("sf.ixlens", "Ampliação da superfície").fmt(Format.PERCENT_1).in(IX, STD).all()
                .help("Quanto o fundo é ampliado em todo o diálogo, do centro para as bordas." + restart));
        put(c("sf.ixamp", "Corte na borda").fmt(Format.PERCENT_1).in(IX, STD).all()
                .help("Deslocamento do fundo no chanfro da borda. Limitado pela ampliação para não dobrar a imagem." + restart));
        put(c("sf.ixband", "Largura do chanfro").fmt(Format.PERCENT_1).in(IX, ADV).all()
                .help("Até onde o chanfro refrativo avança, em fração do raio do canto." + restart));
        put(c("sf.ixdisp", "Dispersão cromática").fmt(Format.PERCENT_1).in(IX, STD).all()
                .help("Franjas coloridas onde o vidro curva, na borda; nenhuma no corpo plano. Reinício." + restart));
        put(c("sf.ixlift", "Clareamento").fmt(Format.GAIN).in(IX, STD).all().step(.05)
                .help("Clareia o fundo refratado sem véu branco: preto e branco ficam fixos." + restart));
        put(c("sf.ixsat", "Saturação").fmt(Format.GAIN).in(IX, ADV).all().step(.05)
                .help("Saturação do fundo refratado; 1 mantém as cores." + restart));
        put(c("sf.ixlight", "Luz de borda").fmt(Format.GAIN).in(IX, STD).all().step(.05)
                .help("Luz que entra pela borda, tirada da cor do fundo; 0 desliga." + restart));
        put(c("sf.ixlwidth", "Alcance da luz de borda").fmt(Format.PX).in(IX, ADV).all().step(1)
                .help("Até onde a luz de borda avança para dentro, em px." + restart));
        put(c("sf.ixbody", "Luz no corpo").fmt(Format.PERCENT_1).in(IX, STD).all()
                .help("Clareia o corpo do vidro em direção a um nível claro, como a luz espalhada da lock screen; nunca escurece. 0 desliga." + restart));
        put(c("sf.ixrim", "Reflexo da borda").fmt(Format.GAIN).in(IX, STD).all().step(.05)
                .help("Reflexo frio no chanfro, mais claro em cima, como o da lock screen. 0 desliga." + restart));
        put(c("sf.ixline", "Contorno luminoso").fmt(Format.GAIN).in(IX, STD).all().step(.01)
                .help("Linha fina e clara no contorno, a aresta do vidro. 0 desliga." + restart));
        put(c("sf.ixprism", "Prisma do contorno").fmt(Format.PX).in(IX, STD).all().step(.25)
                .help("Separa o contorno em vermelho por fora e azul por dentro, em px: as cores que a aresta joga para o lado. 0 = contorno branco." + restart));
        put(c("sf.ixspec", "Brilho especular").fmt(Format.GAIN).in(IX, ADV).all().step(.05)
                .help("Faixa de brilho no meio do chanfro, voltada para a luz de cima. 0 desliga." + restart));
        put(c("sf.ixveil", "Luz que penetra").fmt(Format.PERCENT_1).in(IX, STD).all()
                .help("Parte da luz da borda que avança para dentro do vidro, até o alcance da luz de borda." + restart));
        put(c("sf.ixabsorb", "Absorção da borda").fmt(Format.PERCENT_1).in(IX, STD).all()
                .help("Uma faixa fina logo dentro do contorno absorve parte da luz, mais no lado oposto à luz: um contorno"
                        + " visível sobre fundo claro. Só atua sobre fundo claro; 0 desliga." + restart));
        // Mirrors ix.dim (ConfigRepository): never edited, published with the compositor values.
        put(c("sf.ixundim", "Compensação do escurecimento").fmt(Format.READONLY).in(IX, Tier.INTERNAL).all()
                .help("Segue o escurecimento atrás do diálogo e o desfaz dentro do cartão, que fica com a"
                        + " luz do fundo original." + restart));
    }

    public static Control get(String key) {
        return ALL.get(key);
    }

    public static Collection<Control> all() {
        return Collections.unmodifiableCollection(ALL.values());
    }

    /** Keys a person may edit as a control (not the helper's mode, markers or restart state). */
    public static boolean editable(String key) {
        Control c = ALL.get(key);
        SettingSpec s = SettingsRegistry.get(key);
        return c != null
                && s != null
                && c.tier != Tier.INTERNAL
                && s.type != SettingSpec.Type.READONLY
                && !s.helperOwned();
    }

    /** The few controls shown first on a Clear surface: where the look is made. */
    private static final List<String> CLEAR_PRIMARY_HU = Collections.unmodifiableList(Arrays.asList(
            "sf.hcfold", "sf.hcedge", "sf.hccore", "sf.hcadapt", "sf.hcsat", "sf.hclift", "sf.hchlneutral"));
    private static final List<String> CLEAR_PRIMARY_KG = Collections.unmodifiableList(Arrays.asList(
            "sf.kcfold", "sf.kcedge", "sf.kccore", "sf.kcsat", "sf.kclift"));

    /** The main controls of a surface for the material that decides it (null: no single one). */
    public static List<String> primary(Surface surface, Mode mode, GlassMaterial material) {
        if (material == GlassMaterial.CLEAR) {
            if (surface == Surface.HEADSUP) return CLEAR_PRIMARY_HU;
            if (surface == Surface.KEYGUARD) return CLEAR_PRIMARY_KG;
        }
        return primary(surface, mode);
    }

    /** The few controls shown first on a surface, all active in {@code mode}. */
    public static List<String> primary(Surface surface, Mode mode) {
        switch (surface) {
            case KEYGUARD:
                return mode == Mode.DYNAMIC_LENS
                        ? Arrays.asList("kglens", "kgblurradius", "lightglass", "pillglass")
                        : mode == Mode.STANDARD
                                ? Arrays.asList(
                                        "kgblurradius", "kgdarkfill", "lightglass", "kgrim",
                                        "kgglint")
                                : Arrays.asList("lightglass", "textswap");
            case SHADE:
                return mode == Mode.STANDARD
                        ? Arrays.asList(
                                "liveshaderadius", "shadelightglass", "shadedarkglass", "shadeglint", "paneldim",
                                "shadetone")
                        : Arrays.asList("semradius", "shadelightglass", "shadedarkglass", "paneldim", "shadetone");
            default:
                return mode == Mode.DYNAMIC_LENS
                        ? Arrays.asList("sflens", "semradiuslens", "lightglass", "popuptone")
                        : mode == Mode.STANDARD
                                ? Arrays.asList(
                                        "liveradius", "livedarkfill", "lightglass", "liverim",
                                        "liveglint")
                                : Arrays.asList("lightglass", "lens", "textswap");
        }
    }

    /** Effect layers with a product switch on a surface, with everyday names. */
    public static Map<String, String> layers(Surface surface) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("edge", "Bordas");
        m.put("glint", "Reflexo");
        if (surface != Surface.SHADE) m.put("lens", "Lente");
        m.put("tonemap", "Proteção de contraste");
        if (surface == Surface.SHADE) m.put("per_card_blur", "Desfoque por cartão");
        return m;
    }

    private Controls() {}
}
