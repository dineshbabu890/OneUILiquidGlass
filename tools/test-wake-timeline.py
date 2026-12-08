#!/usr/bin/env python3
"""tools/wake-timeline.py aligns SystemUI and SurfaceFlinger on uptime, never on Probe's header."""
import importlib.util
import io
import contextlib
import os
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("wake_timeline", os.path.join(HERE, "wake-timeline.py"))
wt = importlib.util.module_from_spec(spec)
spec.loader.exec_module(wt)

OFF = 12657309  # R7B: elapsedRealtime - uptime (deep sleep since boot)
LOG = """\
1796641714.449 1 1 I OULG    : v=1 t=%d event=KG_WAKE_DISPLAY state=2 uptime=43915357
1796641714.671 1 1 I OULG    : v=1 t=%d event=KG_WAKE_FRAME viewId=a frame=0 uptime=43915579 sinceOn=222 sx=0.950
1796641714.660 2 2 I OULG_SF : SF_LIFT_USE program=7 bits=2 t=43915568
1796641714.400 2 2 I OULG_SF : SF_BUILD id=v0.46.0/o25/t2/abc/1 version=v0.46.0 optics=25 trace=2 src=abc traceOn=1 pid=2 file=1
""" % (43915357 + OFF, 43915579 + OFF)
R7 = """\
1796641714.449 1 1 I OULG    : v=1 t=%d event=KG_WAKE_DISPLAY state=2
1796641714.671 1 1 I OULG    : v=1 t=%d event=KG_WAKE_FRAME viewId=a frame=0 t=43915579 sinceOn=222
""" % (43915357 + OFF, 43915579 + OFF)


def run(text):
    with tempfile.NamedTemporaryFile("w", suffix=".log", delete=False) as f:
        f.write(text)
    try:
        return wt.parse(f.name)
    finally:
        os.unlink(f.name)


class WakeTimelineTest(unittest.TestCase):
    def test_uses_uptime_not_the_header(self):
        java, sf, _, builds, offsets, epochs, derived, lost = run(LOG)
        self.assertEqual([t for t, _ in java], [43915357, 43915579])
        self.assertEqual(sf[0][0], 43915568)
        self.assertEqual(set(offsets), {OFF})
        self.assertEqual(derived, 0)
        self.assertEqual(lost, 0)
        self.assertTrue(builds[0].startswith("id=v0.46.0/o25/t2/abc/1"))
        # The SF line falls between display on and the first frame, as on the device.
        self.assertTrue(java[0][0] < sf[0][0] < java[1][0])

    def test_round7_frame_time_is_the_payload_and_display_is_derived(self):
        java, _, _, _, offsets, _, derived, _ = run(R7)
        self.assertEqual(offsets, [OFF])
        self.assertEqual(derived, 1)
        self.assertEqual(sorted(t for t, _ in java), [43915357, 43915579])

    def test_clock_check_flags_mixed_clocks(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            self.assertTrue(wt.check_clocks([OFF, OFF + 2], [(0.0, 0), (1.0, 1000)], 20))
            self.assertFalse(wt.check_clocks([OFF, OFF + 400], [], 20))
            self.assertFalse(wt.check_clocks([OFF], [(0.0, 0), (2.0, 1000)], 20))


if __name__ == "__main__":
    unittest.main()
