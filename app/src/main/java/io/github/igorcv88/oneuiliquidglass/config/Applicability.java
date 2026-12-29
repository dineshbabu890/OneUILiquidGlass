package io.github.igorcv88.oneuiliquidglass.config;

import java.util.*;
import java.util.function.Function;

/**
 * Whether a key can change what the device draws right now, and if not, why and how to enable
 * it. Mirrors the reader branches in glass/ and hooks/ (see docs/CONTROL_MATRIX.md); the
 * generated registry's {@code dependencies} string is only a coarse hint and is not used here.
 */
public final class Applicability {
    public enum Kind {
        /** Read by SystemUI in the current branch. */
        ACTIVE,
        /** Saved; the compositor reads it only when it compiles its shaders. */
        NEEDS_RESTART,
        /** No effect in the current mode or with a related setting. */
        INACTIVE,
        /** The surface or the glass is off. */
        OFF,
        /** State, not a control. */
        READ_ONLY
    }

    public static final class Result {
        public final Kind kind;
        /** One short sentence; empty for ACTIVE. */
        public final String reason;

        Result(Kind kind, String reason) {
            this.kind = kind;
            this.reason = reason;
        }

        public boolean usable() {
            return kind == Kind.ACTIVE || kind == Kind.NEEDS_RESTART;
        }

        @Override
        public String toString() {
            return kind + (reason.isEmpty() ? "" : ": " + reason);
        }
    }

    private static final Result ACTIVE = new Result(Kind.ACTIVE, "");

    /** {@code value}: what SystemUI would read for a registry key, or a product flag ("1"/"0"). */
    private final Function<String, String> value;

    public final Mode mode;

    /**
     * The rules of the next compile (a restart loads the lens), consulted for compositor keys when
     * the person means to use the lens; null when the rendering state now is the only context.
     */
    private final Applicability next;

    public Applicability(Function<String, String> value) {
        this(value, null);
    }

    private Applicability(Function<String, String> value, Applicability next) {
        this.value = value;
        this.next = next;
        mode = Mode.of(value);
    }

    /**
     * These rules, with {@code sf.*} keys judged on {@code nextRules}: a lens that is installed but
     * not loaded is a transient unavailability, not a reason to lock its controls
     * (docs/OULG_UI_PLAN/ACTIVATION_AND_BACKUP_CONTRACT.md section 2).
     */
    public Applicability withNext(Applicability nextRules) {
        return new Applicability(value, nextRules);
    }

    /** Whether a compositor key is unusable now only because the lens is not loaded. */
    public boolean pendingActivation(String key, Controls.Surface surface) {
        return next != null && key.startsWith("sf.")
                && !onNow(key, surface).usable() && next.onNow(key, surface).usable();
    }

    private String v(String key) {
        String s = value.apply(key);
        if (s != null) return s;
        SettingSpec spec = SettingsRegistry.get(key);
        return spec == null ? "" : spec.defaultValue;
    }

    private boolean on(String key) {
        return Mode.number(v(key)) >= 1;
    }

    private boolean flag(String key) {
        return !"0".equals(value.apply(key));
    }

    public boolean globalOn() {
        return flag("enabled");
    }

    public boolean surfaceOn(Controls.Surface s) {
        return flag("surface." + s.id + ".enabled");
    }

    public boolean layerOn(Controls.Surface s, String feature) {
        return flag("surface." + s.id + ".feature." + feature + ".enabled");
    }

    private static Result inactive(String reason) {
        return new Result(Kind.INACTIVE, reason);
    }

    private static final String NEEDS_STANDARD = "Usado no vidro padrão",
            NEEDS_LENS = "Usado com a lente dinâmica",
            NEEDS_CAPTURE = "Usado no modo de captura";

    /** The rule for one key in the current mode, ignoring surface and layer switches. */
    public Result rule(String key) {
        boolean standard = mode == Mode.STANDARD,
                lens = mode == Mode.DYNAMIC_LENS,
                capture = mode == Mode.CAPTURE;
        // The pop-up's captured lens band: standard mode with livelens, or a sampling mode.
        boolean band = standard && on("livelens") || capture;
        boolean snell = "snell".equals(v("profile"));
        switch (key) {
            case "qs.track":
            case "qs.lightstyle":
            case "qs.darkfill":
            case "qs.darkcolor":
            case "qs.active":
            case "qs.idle":
                return new Result(Kind.READ_ONLY, "Legado sem efeito visual");
            case "qs.tilelighton":
            case "qs.tilelightonink":
            case "qs.tilelightoffink":
                return on("qs.tilelight") ? ACTIVE : inactive("Ative Discos adaptativos no fundo claro");
            case "qs.tilelightoff":
            case "qs.tilelightoffalpha":
                return on("qs.hideoffdiscs") ? inactive("Desative Discos desligados sem fundo")
                        : on("qs.tilelight") ? ACTIVE : inactive("Ative Discos adaptativos no fundo claro");
            case "qs.tiledarkon":
            case "qs.tiledarkonink":
            case "qs.tiledarkoffink":
                return on("qs.tiledark") ? ACTIVE : inactive("Ative Personalizar discos no fundo colorido");
            case "qs.tiledarkoff":
            case "qs.tiledarkoffalpha":
                return on("qs.hideoffdiscs") ? inactive("Desative Discos desligados sem fundo")
                        : on("qs.tiledark") ? ACTIVE : inactive("Ative Personalizar discos no fundo colorido");
            case "sfrefract":
            case "sf.optics":
            case "sf.norewrite":
            case "sf.clear":
            case "sf.qslight":
                // Developer-only; Android reads the effective property/default without writing.
                return new Result(Kind.READ_ONLY, "Estado lido do aparelho");
            case "backdrop":
            case "liveblur":
                return lens ? inactive(NEEDS_STANDARD + " ou na captura") : ACTIVE;
            case "profile":
            case "disp":
            case "rimblur":
            case "rimhz":
            case "lensmaxage":
            case "lenssettle":
            case "lenstransition":
            case "lensgate":
                return band ? ACTIVE : inactive(requiresBand(standard));
            case "lens":
                if (!band) return inactive(requiresBand(standard));
                return snell ? inactive("Usado com o modelo Lente suave") : ACTIVE;
            case "refract":
            case "ior":
                if (!band) return inactive(requiresBand(standard));
                return snell ? ACTIVE : inactive("Usado com o modelo Física");
            case "blur":
            case "sat":
            case "tint":
            case "hz":
            case "hzkg":
                return capture ? ACTIVE : inactive(NEEDS_CAPTURE);
            case "livelens":
            case "liveradius":
            case "liveshaderadius":
            case "liveoptics":
            case "livesheen":
            case "liveglint":
            case "shadeglint":
            case "kgglint":
            case "liverim":
            case "kgrim":
            case "livedarkalpha":
            case "livedarkfill":
            case "kgdarkalpha":
            case "kgdarkfill":
            case "lightedge":
                return standard ? ACTIVE : inactive(NEEDS_STANDARD);
            case "semradius":
            case "semshape":
            case "shadeblurpath":
                return standard ? inactive("Sem efeito no vidro padrão") : ACTIVE;
            case "semradiuslens":
            case "sflens":
            case "kgoptics":
            case "kgsharedoptics":
            case "huoptics":
            case "kgblurpath":
            case "hublurpath":
                return lens ? ACTIVE : inactive(NEEDS_LENS);
            case "kglinebase":
                // With the dynamic lens and shared optics off, the compositor owns the KG contour
                // and the Java edge pass that carries the basal term is not drawn at all.
                return lens && !on("kgsharedoptics")
                        ? inactive("Ative a Óptica da Now Bar (comparação)")
                        : ACTIVE;
            case "kglens":
                if (!lens) return inactive(NEEDS_LENS);
                return on("kgoptics")
                        ? ACTIVE
                        : inactive("Com o material do pop-up, vale a refração do pop-up");
            case "kgblurradius":
                if (standard) return ACTIVE;
                if (lens)
                    return on("kgblurpath")
                            ? ACTIVE
                            : inactive("Exige o desfoque desenhado no cartão");
                return inactive(NEEDS_STANDARD + " ou com a lente dinâmica");
            case "kgwinblur":
                return capture || mode == Mode.PLAIN_BLUR
                        ? inactive(NEEDS_STANDARD + " ou com a lente dinâmica")
                        : ACTIVE;
            case "pillglass":
                return pillPath() ? ACTIVE : inactive(pillReason());
            case "pillblur":
                if (!pillPath()) return inactive(pillReason());
                return on("pillglass") ? ACTIVE : inactive("Ative o vidro no resumo de ícones");
            case "lightglass":
            case "shadelightglass":
            case "shadedarkglass":
            case "lighttone":
                return on("textswap") ? ACTIVE : inactive("Ative o texto adaptativo");
            case "popuptone":
                return standard || lens ? ACTIVE : inactive(NEEDS_STANDARD);
            case "popuplock":
                return on("popuptone") ? ACTIVE : inactive("Ative o contraste medido no pop-up");
            case "hupolicy":
                if (!on("popuptone")) return inactive("Ative o contraste medido no pop-up");
                return on("popuplock") ? ACTIVE : inactive("Ative o contraste estável");
            case "headertone":
                if (!on("textswap")) return inactive("Ative o texto adaptativo");
                return adaptiveShade() ? ACTIVE : inactive("Use a proteção Adaptativa");
            case "shadebodyneutralgain":
            case "shadebodychromagain":
                // HeadsUpHooks.noBodyLight: only the unlocked shade uses these gains.
                if (lens && on("shaderefract") && on("sf.shaderefract"))
                    return inactive("O vidro refrativo da central não recebe brilho do corpo");
                return adaptiveShade() ? ACTIVE : inactive("Use a proteção Adaptativa");
            case "orphandraw":
            case "lockedshadetone":
            case "shadebodylift":
            case "shadelightadapt":
            case "shadeinkprefer":
            case "shadesample":
            case "shadelocal":
            case "paneldim":
            case "paneldimramp":
            case "shadehdr":
                return adaptiveShade() ? ACTIVE : inactive("Use a proteção Adaptativa");
            case "shadescaleveil":
                if (adaptiveShade()) return inactive("Sem efeito na proteção Adaptativa");
                return "2".equals(v("shadetone")) || lens && "1".equals(v("shadetone"))
                        ? ACTIVE
                        : inactive("Use o véu fixo ou o mapa de tons da lente");
            case "shadediffuse":
            case "shadediffreach":
                // Tagged shade cards (lens + tone map) diffuse in the compositor (profile 2).
                if (lens && "1".equals(v("shadetone")))
                    return inactive("Com o mapa de tons da lente, vale a difusão da lente");
                // Optics 29 (NotificationEdgeLineGain.compositorShadeLight): an admitted refracting card
                // hands its edge diffusion to the compositor rim (sf.clear rm:1).
                return lens && on("shaderefract") && compiledShadeRefract(v("sf.clear")) && compiledShadeRim(v("sf.clear"))
                        ? inactive(SHADE_RIM_OWNS)
                        : ACTIVE;
            case "shadeedgeneutralgain":
            case "shadeedgechromagain":
                // GlassDrawable.edgeChromaFactor: the backdrop is the adaptive protection's measurement.
                return adaptiveShade() ? ACTIVE : inactive("Use a proteção Adaptativa");
            case "shaderefract":
                // Live (SemBlurBridge/BackgroundBlurBridge.shadeRefractReason); admitted only once the
                // running compositor reports sr:1 at optics 27 or later. Never locked: it enables the route.
                if (!lens) return inactive(NEEDS_LENS);
                return compiledShadeRefract(v("sf.clear")) ? ACTIVE : new Result(Kind.NEEDS_RESTART, NEEDS_SR_COMPILED);
            case "shadecardradius":
                // SemBlurBridge.shadeRegionRadius: the card's own radius under the structure operator. Live.
                if (!lens) return inactive(NEEDS_LENS);
                if (!on("shaderefract")) return inactive(NEEDS_SHADE_REFRACT);
                if (!compiledShadeRefract(v("sf.clear"))) return new Result(Kind.NEEDS_RESTART, NEEDS_SR_COMPILED);
                return compiledShadeStruct(v("sf.clear")) ? ACTIVE : inactive(CARD_RADIUS_NEEDS_STRUCT);
            case "shaderegionfade":
            case "shaderefractradius":
                // SemBlurBridge.shadeRegionRadius: the tag's region radius of an admitted card. Live.
                if (!lens) return inactive(NEEDS_LENS);
                if (!on("shaderefract")) return inactive(NEEDS_SHADE_REFRACT);
                // R5e (SemBlurBridge.structureMatches): with the structure operator compiled the cards take
                // the panel's radius; the saved value is kept for when it is not compiled.
                if (key.equals("shaderefractradius") && compiledShadeStruct(v("sf.clear"))) return inactive(STRUCT_MATCHES_RADII);
                return compiledShadeRefract(v("sf.clear")) ? ACTIVE : new Result(Kind.NEEDS_RESTART, NEEDS_SR_COMPILED);
            case "sf.srband":
            case "sf.sramp":
            case "sf.srbody":
            case "sf.srlong":
            case "sf.srdim":
            case "sf.srlight":
            case "sf.srfilter":
            case "sf.sredge":
            case "sf.srcore":
            case "sf.srrim":
                // oulg_sf.c reads them only when the shade program family is compiled (sf.shaderefract 1).
                if (!lens) return inactive(NEEDS_LENS);
                if (!on("sf.shaderefract")) return inactive(NEEDS_SR_MATERIAL);
                if ((key.equals("sf.sredge") || key.equals("sf.srcore")) && number("sf.srfilter") < 1)
                    return inactive("Só atua no filtro de disco (sf.srfilter 1)");
                if (key.equals("sf.srrim") && number("sf.srfilter") >= 1)
                    return inactive("Só atua no filtro nativo (sf.srfilter 0)");
                return restart();
            case "sf.srstruct":
            case "sf.srstructreach":
            case "sf.srstructlo":
            case "sf.srstructtaps":
            case "sf.srstructdiag":
                // sfhook/struct.h: emitted only with the refracting native path and srstruct > 0.
                if (!lens) return inactive(NEEDS_LENS);
                if (!on("sf.shaderefract")) return inactive(NEEDS_SR_MATERIAL);
                if (number("sf.srfilter") >= 1) return inactive("Só atua no filtro nativo (sf.srfilter 0)");
                if (!key.equals("sf.srstruct") && !(number("sf.srstruct") > 0)) return inactive(NEEDS_STRUCT);
                return restart();
            case "shadestructpanel":
                // HeadsUpHooks.panelStruct: live, once the running compositor reports st:1.
                if (!lens) return inactive(NEEDS_LENS);
                if (!on("shaderefract")) return inactive(NEEDS_SHADE_REFRACT);
                return compiledShadeStruct(v("sf.clear")) ? ACTIVE : new Result(Kind.NEEDS_RESTART, NEEDS_STRUCT_COMPILED);
            case "sf.shadecap":
            case "sf.shadelift":
            case "sf.shadediffuse":
            case "sf.shadediffreach":
                if (!lens) return inactive(NEEDS_LENS);
                return "1".equals(v("shadetone"))
                        ? new Result(Kind.NEEDS_RESTART, restartReason())
                        : inactive("Use o mapa de tons da lente na central");
            case "sf.hubloom": {
                // refract.h: the bright-sample weight lives in oulg_disc0 only. Kernels 1-3 build
                // their disc A inline (OULG_FS_HU_BODY_NESTED_FMT) and never read it, so a Clear
                // pop-up on a Gaussian kernel compiles it out; kernel 0 keeps it on disc A (its
                // adaptive disc B does not weight it) and Frosted keeps it whole.
                if (!lens) return inactive(NEEDS_LENS);
                GlassMaterial hu = GlassMaterial.forSurface(this.value, Controls.Surface.HEADSUP);
                double kernel = number("sf.hckernel");
                if (hu == GlassMaterial.CLEAR && number("sf.hcadapt") > 0 && kernel >= 1 && kernel <= 3) return inactive(NEEDS_KERNEL0);
                return restart();
            }
            case "qs.edgeblur":
                // The blur of the profile-3 regions: only the dynamic lens draws them. Live.
                return lens ? ACTIVE : inactive(NEEDS_LENS);
            // InstallerX operation dialog (diagnostics/installerx/IxLook; refract.h OULG_FS_IX_*).
            case "ix.dim":
            case "ix.tint":
            case "ix.outblur":
                return ACTIVE;
            case "ix.blur":
                // Only the dialog's own compositor lens uses this region radius (sf.clear ix:1).
                if (compiledIx(v("sf.clear"))) return ACTIVE;
                return number("sf.ix") == 1 && lens ? new Result(Kind.NEEDS_RESTART, restartReason()) : inactive(NEEDS_IX);
            case "sf.ix":
                return lens ? restart() : inactive(NEEDS_LENS);
            case "sf.ixlens":
            case "sf.ixamp":
            case "sf.ixband":
            case "sf.ixdisp":
            case "sf.ixlift":
            case "sf.ixsat":
            case "sf.ixlight":
            case "sf.ixlwidth":
            case "sf.ixbody":
            case "sf.ixrim":
            case "sf.ixline":
            case "sf.ixprism":
            case "sf.ixspec":
            case "sf.ixveil":
            case "sf.ixundim":
            case "sf.ixabsorb":
                if (!lens) return inactive(NEEDS_LENS);
                return number("sf.ix") == 1 ? restart() : inactive(NEEDS_IX);
            default:
                if (key.startsWith("sf.")) {
                    Result material = materialRule(key);
                    if (material != null) return material;
                    return lens
                            ? new Result(Kind.NEEDS_RESTART, restartReason())
                            : inactive(NEEDS_LENS);
                }
                return ACTIVE;
        }
    }

    static final String NEEDS_SHADE_REFRACT = "Ative a Refração dos cartões",
            NEEDS_SR_MATERIAL = "Ative o Material refrativo do compositor",
            NEEDS_SR_COMPILED = "Requer o Material refrativo do compositor compilado (sr:1); aplicado após reiniciar o userspace",
            SHADE_RIM_OWNS = "Com a luz de borda do compositor (rm:1), a borda dos cartões refrativos usa a cor amostrada";

    /** Optics of the first library that compiles the unlocked-shade refraction (Tuning.SHADE_REFRACT_OPTICS). */
    static final int SHADE_REFRACT_OPTICS = 27;

    /**
     * Tuning.compiledShadeRefract, pure Java: debug.oulg.sf.clear carries sr:1 at optics 27 or later.
     * The observed identity, not the desired property: a saved sf.shaderefract=1 is pending until a restart.
     */
    static boolean compiledShadeRefract(String state) {
        if (state == null) return false;
        boolean sr = false;
        int optics = -1;
        for (String raw : state.split(",")) {
            String part = raw.trim();
            if (part.equals("sr:1")) sr = true;
            else if (part.startsWith("o:")) {
                try { optics = Integer.parseInt(part.substring(2).trim()); } catch (NumberFormatException e) { optics = -1; }
            }
        }
        return sr && optics >= SHADE_REFRACT_OPTICS;
    }

    /** Tuning.compiledShadeStruct: sf.clear st:1 (PR 235 R5). */
    static boolean compiledShadeStruct(String state) {
        if (state == null) return false;
        for (String raw : state.split(",")) if (raw.trim().equals("st:1")) return true;
        return false;
    }

    /** Tuning.compiledShadeRim: sf.clear rm:1 (optics 29). */
    static boolean compiledShadeRim(String state) {
        if (state == null) return false;
        for (String raw : state.split(",")) if (raw.trim().equals("rm:1")) return true;
        return false;
    }

    static final String STRUCT_MATCHES_RADII = "Com a supressão de estruturas compilada, os cartões usam o raio do painel";
    static final String CARD_RADIUS_NEEDS_STRUCT = "Sem a supressão de estruturas compilada, vale o Blur da região refrativa";
    static final String NEEDS_STRUCT = "Ligue a supressão de estruturas (sf.srstruct acima de 0)",
            NEEDS_STRUCT_COMPILED = "Compile a supressão de estruturas (sf.srstruct acima de 0) e reinicie o userspace";
    static final String NEEDS_CLEAR = "Usado com o vidro Transparente",
            NEEDS_FROSTED = "Usado com o vidro Fosco",
            NEEDS_MENISCUS_OFF = "Só funciona com o menisco desligado",
            NEEDS_MATERIAL_BLOCK = "Exige saturação, escurecimento ou clareamento",
            NEEDS_VEIL = "Só funciona com o véu acima de 0",
            NEEDS_KERNEL0 = "Sem efeito nos kernels gaussianos com o Desfoque adaptativo ligado; use o Original ou desligue o Desfoque adaptativo",
            NEEDS_ADAPTIVE = "Exige o desfoque adaptativo ligado";

    /**
     * The material rules of a compositor key (see {@link GlassMaterial}): a Clear parameter acts
     * only while its profile is compiled clear, an optics-11 knob only while it is not, and a few
     * Clear parameters depend on another. Null when the key has no material rule, so the generic
     * compositor rule applies. A per-card selector (2) keeps both groups active.
     */
    private Result materialRule(String key) {
        GlassMaterial.Scope scope = GlassMaterial.scope(key);
        if (scope == GlassMaterial.Scope.COMMON) return null;
        Controls.Control control = Controls.get(key);
        Controls.Surface profile = control == null || control.surfaces.isEmpty()
                ? Controls.Surface.HEADSUP : control.surfaces.iterator().next();
        GlassMaterial material = GlassMaterial.forSurface(this.value, profile);
        boolean perCard = material == null;
        if (!perCard && !(scope == GlassMaterial.Scope.CLEAR_ONLY ? material == GlassMaterial.CLEAR
                : material == GlassMaterial.FROSTED))
            return inactive(scope == GlassMaterial.Scope.CLEAR_ONLY ? NEEDS_CLEAR : NEEDS_FROSTED);
        if (mode != Mode.DYNAMIC_LENS) return inactive(NEEDS_LENS);
        switch (key) {
            case "sf.hcamp": return number("sf.hcfold") > 0 ? inactive(NEEDS_MENISCUS_OFF) : restart();
            case "sf.kcamp": return number("sf.kcfold") > 0 ? inactive(NEEDS_MENISCUS_OFF) : restart();
            case "sf.kclevel": return number("sf.kcveil") > 0 ? restart() : inactive(NEEDS_VEIL);
            case "sf.hchlneutral":
                // Its selection reads the adaptive body's luma deviation (refract.h oulg_hu_hl_on).
                return number("sf.hcadapt") > 0 ? restart() : inactive(NEEDS_ADAPTIVE);
            case "sf.hcneutral":
                // The library raises scrimmax to scrim before testing the block (refract.h).
                return number("sf.hcsat") != 1 || Math.max(number("sf.hcscrimmax"), number("sf.hcscrim")) > 0
                        || number("sf.hclift") > 0
                        ? restart() : inactive(NEEDS_MATERIAL_BLOCK);
            default: return restart();
        }
    }

    static final String NEEDS_IX = "Ligue a Lente do compositor do diálogo";

    /** Whether the running compositor compiled the InstallerX dialog lens (sf.clear ix:1). */
    static boolean compiledIx(String state) {
        if (state == null) return false;
        for (String token : state.split(",")) if (token.trim().equals("ix:1")) return true;
        return false;
    }

    private static Result restart() {
        return new Result(Kind.NEEDS_RESTART, restartReason());
    }

    private double number(String key) {
        return Mode.number(v(key));
    }

    private static String requiresBand(boolean standard) {
        return standard ? "Ative a faixa de lente no pop-up" : NEEDS_STANDARD + " com a faixa de lente";
    }

    private static String restartReason() {
        return "Aplicado ao reiniciar o userspace";
    }

    private boolean adaptiveShade() {
        return "3".equals(v("shadetone"));
    }

    /** HeadsUpHooks.pillSurface: the drawable blur path (standard mode, or the lens with kgblurpath=1). */
    private boolean pillPath() {
        return mode == Mode.STANDARD || mode == Mode.DYNAMIC_LENS && on("kgblurpath");
    }

    private String pillReason() {
        return mode == Mode.DYNAMIC_LENS
                ? "Exige o desfoque desenhado no cartão"
                : NEEDS_STANDARD + " ou com a lente dinâmica";
    }

    /**
     * The full answer for a key shown on a surface: global switch, surface switch, the effect
     * layer it belongs to and the mode rule, in that order.
     */
    public Result on(String key, Controls.Surface surface) {
        return next != null && key.startsWith("sf.") ? next.onNow(key, surface) : onNow(key, surface);
    }

    /** As {@link #on} but always for the rendering state now. */
    public Result onNow(String key, Controls.Surface surface) {
        Result rule = rule(key);
        if (rule.kind == Kind.READ_ONLY) return rule;
        Controls.Control c = Controls.get(key);
        Set<Controls.Surface> where =
                c == null || c.surfaces.isEmpty()
                        ? EnumSet.allOf(Controls.Surface.class)
                        : c.surfaces;
        if (!globalOn()) return new Result(Kind.OFF, "O vidro está desligado");
        if (key.startsWith("qs.") || key.startsWith("sf.qs")) {
            if (!flag(ProductFlags.QUICK_SETTINGS)) return new Result(Kind.OFF, "Ative Central de controle");
            return rule;
        }
        if (surface != null && where.contains(surface)) {
            if (!surfaceOn(surface))
                return new Result(Kind.OFF, "O vidro está desligado em " + surface.label);
        } else {
            boolean any = false;
            for (Controls.Surface s : where) any |= surfaceOn(s);
            if (!any) return new Result(Kind.OFF, "O vidro está desligado onde este ajuste vale");
        }
        if (c != null && c.feature != null) {
            boolean any = false;
            for (Controls.Surface s : where)
                if ((surface == null || s == surface || !where.contains(surface))
                        && layerOn(s, c.feature)) any = true;
            if (!any) return inactive("A camada " + layerName(c.feature) + " está desligada");
        }
        return rule;
    }

    /** Whether a layer switch changes anything on a surface in the current mode. */
    public Result layer(Controls.Surface surface, String feature) {
        if (!globalOn()) return new Result(Kind.OFF, "O vidro está desligado");
        if (!surfaceOn(surface))
            return new Result(Kind.OFF, "O vidro está desligado em " + surface.label);
        switch (feature) {
            case "glint":
                return mode == Mode.STANDARD ? ACTIVE : inactive(NEEDS_STANDARD);
            case "lens":
                if (surface == Controls.Surface.SHADE)
                    return inactive("A central não usa lente");
                if (mode == Mode.DYNAMIC_LENS || mode == Mode.CAPTURE) return ACTIVE;
                if (surface == Controls.Surface.HEADSUP)
                    return on("livelens") ? ACTIVE : inactive("Ative a faixa de lente no pop-up");
                return inactive(NEEDS_LENS);
            case "per_card_blur":
                return on("shadeblur") ? ACTIVE : inactive("Ative o desfoque próprio por cartão");
            default:
                return ACTIVE;
        }
    }

    static String layerName(String feature) {
        for (Controls.Surface s : Controls.Surface.values()) {
            String name = Controls.layers(s).get(feature);
            if (name != null) return name;
        }
        return feature;
    }
}
