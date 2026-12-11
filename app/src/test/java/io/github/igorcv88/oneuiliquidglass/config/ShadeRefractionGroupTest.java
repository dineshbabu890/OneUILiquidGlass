package io.github.igorcv88.oneuiliquidglass.config;

import io.github.igorcv88.oneuiliquidglass.config.product.ProductLayout;
import io.github.igorcv88.oneuiliquidglass.config.product.ProductLayout.Destination;
import io.github.igorcv88.oneuiliquidglass.config.product.ProductLayout.Group;
import io.github.igorcv88.oneuiliquidglass.config.product.ProductLayout.Route;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/** Round R3.1: the unlocked shade's refraction group, its activation and its reasons. */
public final class ShadeRefractionGroupTest {
    static final List<String> GROUP = Arrays.asList("shaderefract", "sf.shaderefract", "sf.sramp", "sf.srband",
            "sf.srbody", "sf.srlong", "shaderefractradius", "sf.srfilter", "sf.sredge", "sf.srcore", "sf.srrim",
            "sf.srlight", "sf.srdim");
    static final String CLEAR29 = "hu:1,kg:1,hl:0.300,kl:0.350,o:29,t:3,sr:1,rf:0,rm:1";

    private static Applicability rules(String clear, String... saved) {
        Map<String, String> s = new HashMap<>();
        for (int i = 0; i < saved.length; i += 2) s.put(saved[i], saved[i + 1]);
        Map<String, String> observed = new HashMap<>();
        observed.put("sfrefract", "1");
        if (clear != null) observed.put("sf.clear", clear);
        return new ControlState(s, observed, Collections.emptyMap(), true).applicability();
    }

    private static Group group(Route r, String id) {
        for (Group g : ProductLayout.details(Controls.Surface.SHADE, r)) if (g.id.equals(id)) return g;
        return null;
    }

    @Test public void refractionGroupIsInTheShadeLensRouteOnly() {
        Group g = group(Route.LENS_FROSTED, "refraction");
        assertNotNull(g);
        assertEquals(GROUP, g.keys);
        for (Route r : new Route[] {Route.STANDARD, Route.CAPTURE, Route.PLAIN_BLUR}) assertNull(r.name(), group(r, "refraction"));
        for (String k : GROUP) assertEquals(k, Destination.DETAIL, ProductLayout.destination(k));
    }

    @Test public void diagnosticsStayTechnicalAndNothingIsDuplicated() {
        assertEquals(Destination.DIAGNOSTIC, ProductLayout.destination("shaderefractdiag"));
        assertEquals(Destination.DIAGNOSTIC, ProductLayout.destination("sf.srdiag"));
        Set<String> technical = new HashSet<>();
        for (Group g : ProductLayout.technical()) technical.addAll(g.keys);
        for (String k : GROUP) assertFalse(k, technical.contains(k));
        Map<String, Integer> seen = new HashMap<>();
        for (Group g : ProductLayout.details(Controls.Surface.SHADE, Route.LENS_FROSTED))
            for (String k : g.keys) seen.merge(k, 1, Integer::sum);
        for (String k : ProductLayout.main(Controls.Surface.SHADE, Route.LENS_FROSTED)) seen.merge(k, 1, Integer::sum);
        for (Map.Entry<String, Integer> e : seen.entrySet()) assertEquals(e.getKey(), 1, (int) e.getValue());
    }

    @Test public void everyKeyHasAControlAndAConsumerBranch() {
        for (String k : GROUP) {
            assertNotNull(k, Controls.get(k));
            assertNotNull(k, SettingsRegistry.get(k));
            assertNotEquals(k, Controls.Section.TECHNICAL, Controls.get(k).section);
        }
    }

    @Test public void theRouteSwitchesAreNeverLocked() {
        // Off and not compiled: the switches that enable the route stay usable.
        Applicability off = rules(null);
        assertTrue(off.rule("shaderefract").usable());
        assertTrue(off.rule("sf.shaderefract").usable());
        assertEquals(Applicability.Kind.NEEDS_RESTART, off.rule("shaderefract").kind);
        // Compiled (sr:1 at optics 29): live.
        assertEquals(Applicability.Kind.ACTIVE, rules(CLEAR29).rule("shaderefract").kind);
    }

    @Test public void compiledParametersNeedTheCompiledMaterial() {
        Applicability off = rules(CLEAR29);
        assertEquals(Applicability.Kind.INACTIVE, off.rule("sf.sramp").kind);
        assertEquals(Applicability.NEEDS_SR_MATERIAL, off.rule("sf.sramp").reason);
        Applicability on = rules(CLEAR29, "sf.shaderefract", "1");
        for (String k : new String[] {"sf.sramp", "sf.srband", "sf.srbody", "sf.srlong", "sf.srdim", "sf.srlight", "sf.srfilter", "sf.srrim"})
            assertEquals(k, Applicability.Kind.NEEDS_RESTART, on.rule(k).kind);
    }

    @Test public void filterDecidesBlurAndRim() {
        Applicability nativeFilter = rules(CLEAR29, "sf.shaderefract", "1", "sf.srfilter", "0");
        assertEquals(Applicability.Kind.INACTIVE, nativeFilter.rule("sf.sredge").kind);
        assertEquals(Applicability.Kind.INACTIVE, nativeFilter.rule("sf.srcore").kind);
        assertEquals(Applicability.Kind.NEEDS_RESTART, nativeFilter.rule("sf.srrim").kind);
        Applicability disc = rules(CLEAR29, "sf.shaderefract", "1", "sf.srfilter", "1");
        assertEquals(Applicability.Kind.NEEDS_RESTART, disc.rule("sf.sredge").kind);
        assertEquals(Applicability.Kind.NEEDS_RESTART, disc.rule("sf.srcore").kind);
        assertEquals(Applicability.Kind.INACTIVE, disc.rule("sf.srrim").kind);
    }

    @Test public void radiusNeedsTheCardRefraction() {
        assertEquals(Applicability.Kind.INACTIVE, rules(CLEAR29).rule("shaderefractradius").kind);
        assertEquals(Applicability.Kind.ACTIVE, rules(CLEAR29, "shaderefract", "1").rule("shaderefractradius").kind);
        assertEquals(Applicability.Kind.NEEDS_RESTART, rules(null, "shaderefract", "1").rule("shaderefractradius").kind);
    }

    @Test public void moduleDiffusionIsInactiveWhileTheCompositorRimOwnsTheEdge() {
        Applicability rim = rules(CLEAR29, "shaderefract", "1", "shadetone", "3");
        assertEquals(Applicability.Kind.INACTIVE, rim.rule("shadediffuse").kind);
        assertEquals(Applicability.Kind.INACTIVE, rim.rule("shadediffreach").kind);
        assertEquals(Applicability.Kind.ACTIVE, rules(CLEAR29.replace("rm:1", "rm:0"), "shaderefract", "1", "shadetone", "3")
                .rule("shadediffuse").kind);
        assertEquals(Applicability.Kind.ACTIVE, rules(CLEAR29, "shadetone", "3").rule("shadediffuse").kind);
    }

    @Test public void compiledIdentityParsesLikeTheModule() {
        assertTrue(Applicability.compiledShadeRefract(CLEAR29));
        assertFalse(Applicability.compiledShadeRefract("hu:0,kg:0,o:26,sr:1"));
        assertFalse(Applicability.compiledShadeRefract("hu:0,kg:0,o:29,sr:0"));
        assertFalse(Applicability.compiledShadeRefract(null));
        assertTrue(Applicability.compiledShadeRim(CLEAR29));
        assertFalse(Applicability.compiledShadeRim("o:29,sr:1,rf:0"));
    }

    @Test public void approvedPanelDimIsDescribed() {
        assertTrue(SettingsRegistry.get("sf.srdim").explanation.contains("0.17"));
    }

    @Test public void newGainsAreLiveDefaultOneAndBounded() {
        for (String k : new String[] {"shadebodyneutralgain", "shadebodychromagain", "shadeedgeneutralgain", "shadeedgechromagain"}) {
            SettingSpec s = SettingsRegistry.get(k);
            assertNotNull(k, s);
            assertEquals(k, 1.0, Double.parseDouble(s.defaultValue), 0);
            assertEquals(k, 0.0, s.min, 0);
            assertEquals(k, 2.0, s.max, 0);
            assertEquals(k, Destination.DETAIL, ProductLayout.destination(k));
            assertTrue(k, Controls.get(k).surfaces.contains(Controls.Surface.SHADE));
            assertEquals(k, 1, Controls.get(k).surfaces.size());
        }
        assertEquals(Destination.BEHAVIOR, ProductLayout.destination("shadeinkprefer"));
        assertEquals("1", SettingsRegistry.get("shadeinkprefer").defaultValue);
    }
}
