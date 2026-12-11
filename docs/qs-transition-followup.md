# Quick Settings after physical validation of 1c0b023942

The no-trace benchmark recorded 298 rendered frames, 104 missed frame deadlines, 78 slow UI-thread events and four GPU samples in buckets of 8 ms or longer. The separate connectivity trace recorded aligned popup geometry at 1311 × 1371 and a Compose background at 1312 × 1372. The optical geometry log is capped per node, so this does not prove what was submitted on the final frame.

A verified inner/outer popup pair now tolerates independent rounding by one pixel while still checking the transformed origin. The popup shader draws only when its aligned compositor region was recorded for that draw and consumes its radius and recorded geometry. The regular tile shader skips the same detail-scene interval as the region. The shared alpha walk retains its 48-ancestor limit and per-frame validity rules, with reusable traversal storage and no per-step alpha-result allocations. No result from these changes has been measured on device yet.

## Settings selectors

In the supplied Settings_17.apk, BluetoothScanDialog and WifiPickerDialog both launch separate AndroidX DialogFragments. Their concrete BluetoothScanDialogFragment and WifiPickerDialogFragment implementations build androidx.appcompat.app.AlertDialog in onCreateDialog and call seslSetBackgroundBlurEnabled on the returned instance. The Activity decor probed earlier is not the dialog's authoritative window. The fragment-owned dialog is the entry point for the follow-up material, which is outside this Quick Settings patch.
