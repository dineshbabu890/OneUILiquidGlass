#!/usr/bin/env python3
"""Host contracts for the SfLive bundle, single-APK publication and restricted Android entry points."""
import pathlib,re,unittest,xml.etree.ElementTree as ET
ROOT=pathlib.Path(__file__).resolve().parents[1]
class DistributionTests(unittest.TestCase):
    def test_release_uploads_apk_only_and_builds_live_bundle_before_apk(self):
        workflow=(ROOT/'.github/workflows/release.yml').read_text()
        publish=workflow.split('gh release create "$RELEASE_TAG"',1)[1].split('--verify-tag',1)[0]
        self.assertEqual(publish.count('"$RELEASE_ASSET"'),1)
        for obsolete in ('MODULE_ASSET','LIVE_ASSET','.sha256'):self.assertNotIn(obsolete,publish)
        self.assertLess(workflow.index('Build SurfaceFlinger live bundle'),workflow.index('Test, lint and assemble release APK'))
        self.assertIn('assets/sfhook/',workflow)
        for file in ('oulg_inject','liboulg_sf.so','oulg-live.sh','allowed_fingerprints','live.prop'):self.assertIn(file,workflow)
        self.assertIn('build/apk-assets',(ROOT/'app/build.gradle').read_text())
    def test_manifest_keeps_scope_and_actions_restricted(self):
        manifest=ET.parse(ROOT/'app/src/main/AndroidManifest.xml');ns='{http://schemas.android.com/apk/res/android}'
        receivers={r.get(ns+'name'):r for r in manifest.findall('application/receiver')}
        self.assertEqual(receivers['.TestNotificationReceiver'].get(ns+'exported'),'false')
        self.assertEqual(receivers['.ConfigReadReceiver'].get(ns+'permission'),'android.permission.STATUS_BAR')
        self.assertNotIn('android.permission.INTERNET',[p.get(ns+'name') for p in manifest.findall('uses-permission')])
    def test_helper_owned_mode_cannot_shadow_injector(self):
        repository=(ROOT/'app/src/main/java/io/github/igorcv88/oneuiliquidglass/config/ConfigRepository.java').read_text()
        client=(ROOT/'app/src/main/java/io/github/igorcv88/oneuiliquidglass/config/ConfigClient.java').read_text()
        self.assertIn('!spec.helperOwned()',repository);self.assertIn('!spec.helperOwned()',client)
        self.assertFalse((ROOT/'app/src/main/java/io/github/igorcv88/oneuiliquidglass/modules/RootOperations.java').exists())
    def test_registry_has_exact_active_reader_coverage(self):
        java=(ROOT/'app/src/main/java/io/github/igorcv88/oneuiliquidglass/glass/Tuning.java').read_text()
        java+=(ROOT/'app/src/main/java/io/github/igorcv88/oneuiliquidglass/glass/QsStyle.java').read_text()
        # The InstallerX dialog keys (ix.*) are read in the installer process by IxLook.
        java+=(ROOT/'app/src/main/java/io/github/igorcv88/oneuiliquidglass/diagnostics/installerx/IxLook.java').read_text()
        c=(ROOT/'sfhook/oulg_sf.c').read_text();registry=(ROOT/'app/src/main/java/io/github/igorcv88/oneuiliquidglass/config/SettingsRegistry.java').read_text()
        readers=set(re.findall(r'(?:number|prop|color|iconColor)\("([a-z0-9.]+)"',java))|set(re.findall(r'debug\.oulg\.([a-z0-9.]+)',c))
        specs=set(re.findall(r'add\(new SettingSpec\("([a-z0-9.]+)"',registry))
        # qslayers is an existing, explicitly armed string selector, not a persisted numeric control.
        selector=(ROOT/'app/src/main/java/io/github/igorcv88/oneuiliquidglass/hooks/QsLayerIsolation.java').read_text()
        self.assertIn('PROP = "debug.oulg.qslayers"', selector)
        self.assertIn('strcmp(qs_isolation, "container@1312x1372:128") == 0', c)
        readers.remove('qslayers')
        # Optics 30 technical kill-switches (governed automatically by sf.shaderefract/srstruct; not UI controls).
        # PR239: shadeinkonly/shadeexcept are kill-switches; sf.xfadediag is the collector-owned diagnostic.
        for k in ('sf.srtonemap', 'sf.qsstruct', 'sf.qsxfade', 'sf.dedupcompile', 'sf.xfadediag', 'shadeinkonly', 'shadeexcept'):
            readers.discard(k)
        self.assertEqual(len(specs),len(readers));self.assertEqual(readers,specs)
    def test_compositor_defaults_are_valid_helper_decimals(self):
        catalogue=(ROOT/'docs/PROPERTY_CATALOG_2026-10-26.md').read_text()
        registry=(ROOT/'app/src/main/java/io/github/igorcv88/oneuiliquidglass/config/SettingsRegistry.java').read_text()
        defaults={key:default.strip('`').split(' ')[0]
            for key,default in re.findall(r'^\| `(sf\.[a-z]+)` \| ([^|]+) \|',catalogue,re.M)
            if key not in ('sf.optics','sf.clear')}  # read-only markers, not helper decimals
        self.assertIn('sf.qslight',defaults)
        self.assertEqual('0.90',defaults['sf.qslight'])
        for key,default in defaults.items():
            self.assertRegex(default,r'^-?[0-9]+(?:\.[0-9]+)?$',key)
            match=re.search(r'add\(new SettingSpec\("'+re.escape(key)+r'"[^\n]*?SettingSpec.Type\.\w+,"([^"]+)"',registry)
            self.assertIsNotNone(match,key)
            self.assertEqual(default,match.group(1),key)
    def test_notification_line_gain_is_initialized_by_every_shared_shader_consumer(self):
        java_root=ROOT/'app/src/main/java/io/github/igorcv88/oneuiliquidglass'
        consumers={p.relative_to(java_root).as_posix():p.read_text()
            for p in java_root.rglob('*.java')
            if p.name!='EdgePrograms.java' and re.search(
                r'new RuntimeShader\(LiquidGlassShader\.SOURCE\)|EdgePrograms\.source\(',p.read_text())}
        # Require review when a new SOURCE consumer is added, direct or through the shared program
        # (EdgePrograms): shader uniforms default to 0, or to what another card left in them.
        self.assertEqual(set(consumers),{'glass/GlassDrawable.java','hooks/QsCapsuleOptics.java'})
        # Round R3: the unlocked shade's edge gain multiplies it (exactly 1 at defaults).
        self.assertIn('setFloatUniform("notificationLineGain", notificationLineGain * edgeGain)',
            consumers['glass/GlassDrawable.java'])
        self.assertIn('setFloatUniform("notificationLineGain", 1f)',
            consumers['hooks/QsCapsuleOptics.java'])
if __name__=='__main__':unittest.main()
