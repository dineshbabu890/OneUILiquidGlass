package io.github.igorcv88.oneuiliquidglass.config;

import io.github.igorcv88.oneuiliquidglass.config.product.ProductLayout;
import io.github.igorcv88.oneuiliquidglass.config.product.ProductLayout.Destination;
import io.github.igorcv88.oneuiliquidglass.config.product.ProductLayout.Group;
import io.github.igorcv88.oneuiliquidglass.config.product.ProductLayout.Route;
import io.github.igorcv88.oneuiliquidglass.live.SfLive;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/** PR 235 R5: the controls of the shade structure operator (sfhook/struct.h) and the panel's tag. */
public final class ShadeStructControlsTest {
    static final List<String> COMPILED = Arrays.asList("sf.srstruct", "sf.srstructreach", "sf.srstructlo", "sf.srstructtaps", "sf.srstructdiag");
    static final String CLEAR29 = "hu:1,kg:1,hl:0.300,kl:0.350,o:29,t:3,sr:1,rf:0,rm:1";
    static final String CLEAR_ST = CLEAR29 + ",st:1";

    private static Applicability rules(String clear, String... saved) {
        Map<String, String> s = new HashMap<>();
        for (int i = 0; i < saved.length; i += 2) s.put(saved[i], saved[i + 1]);
        Map<String, String> observed = new HashMap<>();
        observed.put("sfrefract", "1");
        if (clear != null) observed.put("sf.clear", clear);
        return new ControlState(s, observed, Collections.emptyMap(), true).applicability();
    }

    @Test public void everyKeyHasAControlARegistryRowAndAWritableHelperName() {
        for (String k : COMPILED) {
            assertNotNull(k, Controls.get(k));
            assertNotNull(k, SettingsRegistry.get(k));
            assertTrue(k, SfLive.WRITABLE.contains(k.substring(3)));
        }
        assertNotNull(Controls.get("shadestructpanel"));
        assertNotNull(SettingsRegistry.get("shadestructpanel"));
        // Off by default: the compositor emits nothing and keeps the optics-29 text.
        assertEquals("0", SettingsRegistry.get("sf.srstruct").defaultValue);
        assertEquals("96", SettingsRegistry.get("sf.srstructreach").defaultValue);
        assertEquals("0.08", SettingsRegistry.get("sf.srstructlo").defaultValue);
        assertEquals("8", SettingsRegistry.get("sf.srstructtaps").defaultValue);
        assertEquals("0", SettingsRegistry.get("sf.srstructdiag").defaultValue);
        assertEquals("1", SettingsRegistry.get("shadestructpanel").defaultValue);
    }

    @Test public void placedWithTheShadeBlurAndTheDiagnosticIsTechnical() {
        Group blur = null;
        for (Group g : ProductLayout.details(Controls.Surface.SHADE, Route.LENS_FROSTED)) if (g.id.equals("blur")) blur = g;
        assertNotNull(blur);
        assertTrue(blur.keys.containsAll(Arrays.asList("sf.srstruct", "shadestructpanel", "sf.srstructreach", "sf.srstructlo", "sf.srstructtaps")));
        assertEquals(Destination.DIAGNOSTIC, ProductLayout.destination("sf.srstructdiag"));
    }

    @Test public void compiledParametersNeedTheRefractingNativePathAndTheStrength() {
        Applicability noMaterial = rules(CLEAR29, "sf.srstruct", "0.85");
        for (String k : COMPILED) assertEquals(k, Applicability.NEEDS_SR_MATERIAL, noMaterial.rule(k).reason);
        Applicability disc = rules(CLEAR29, "sf.shaderefract", "1", "sf.srfilter", "1", "sf.srstruct", "0.85");
        for (String k : COMPILED) assertEquals(k, Applicability.Kind.INACTIVE, disc.rule(k).kind);
        Applicability zero = rules(CLEAR29, "sf.shaderefract", "1");
        assertEquals(Applicability.Kind.NEEDS_RESTART, zero.rule("sf.srstruct").kind);
        for (String k : COMPILED.subList(1, COMPILED.size())) assertEquals(k, Applicability.NEEDS_STRUCT, zero.rule(k).reason);
        Applicability on = rules(CLEAR29, "sf.shaderefract", "1", "sf.srstruct", "0.85");
        for (String k : COMPILED) assertEquals(k, Applicability.Kind.NEEDS_RESTART, on.rule(k).kind);
    }

    @Test public void panelSwitchIsLiveOnceSt1IsReported() {
        assertEquals(Applicability.Kind.INACTIVE, rules(CLEAR_ST).rule("shadestructpanel").kind);
        Applicability notCompiled = rules(CLEAR29, "shaderefract", "1");
        assertEquals(Applicability.Kind.NEEDS_RESTART, notCompiled.rule("shadestructpanel").kind);
        assertEquals(Applicability.NEEDS_STRUCT_COMPILED, notCompiled.rule("shadestructpanel").reason);
        assertEquals(Applicability.Kind.ACTIVE, rules(CLEAR_ST, "shaderefract", "1").rule("shadestructpanel").kind);
    }

    /** PR 236 follow-up: the card's own radius is live under the operator, placed with the shade blur, default -1. */
    @Test public void theCardsOwnRadiusIsLiveUnderTheOperator() {
        assertNotNull(Controls.get("shadecardradius"));
        assertEquals("-1", SettingsRegistry.get("shadecardradius").defaultValue);
        assertEquals(Applicability.Kind.INACTIVE, rules(CLEAR_ST).rule("shadecardradius").kind);
        assertEquals(Applicability.Kind.NEEDS_RESTART, rules(null, "shaderefract", "1").rule("shadecardradius").kind);
        Applicability.Result noStruct = rules(CLEAR29, "shaderefract", "1").rule("shadecardradius");
        assertEquals(Applicability.Kind.INACTIVE, noStruct.kind);
        assertEquals(Applicability.CARD_RADIUS_NEEDS_STRUCT, noStruct.reason);
        assertEquals(Applicability.Kind.ACTIVE, rules(CLEAR_ST, "shaderefract", "1").rule("shadecardradius").kind);
        Group blur = null;
        for (Group g : ProductLayout.details(Controls.Surface.SHADE, Route.LENS_FROSTED)) if (g.id.equals("blur")) blur = g;
        assertNotNull(blur);
        assertTrue(blur.keys.contains("shadecardradius"));
    }

    /** R5e: with the operator compiled the card radius follows the panel; the saved value is shown inactive. */
    @Test public void theCardRadiusIsMatchedWhileTheOperatorIsCompiled() {
        assertEquals(Applicability.Kind.ACTIVE, rules(CLEAR29, "shaderefract", "1").rule("shaderefractradius").kind);
        Applicability.Result r = rules(CLEAR_ST, "shaderefract", "1", "shaderefractradius", "20").rule("shaderefractradius");
        assertEquals(Applicability.Kind.INACTIVE, r.kind);
        assertEquals(Applicability.STRUCT_MATCHES_RADII, r.reason);
    }
}
