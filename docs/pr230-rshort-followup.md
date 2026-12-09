# PR 230 follow-up after RSHORT

RSHORT on a0598c933b reports 293 frames, 76 janky frames and 73 Slow UI thread events. The GPU histogram does not show a proportional shift. The same capture records 95 region creations, 95 releases and 66 released bindings during the QS session. The previous draw hook also scanned every active region for diagnostics after each draw, and placement alpha traversed shared Compose ancestors repeatedly.

The patch keeps the drawable on a compatible rebind of the same node and parks invalid transitional tags at zero alpha. It indexes pending specs by identity and shares Compose alpha results within the traversal. Stable Wi-Fi and Bluetooth geometry, profile and optics are unchanged. QS_EDGE_STATUS reports lifetime rebind and alpha-cache counts plus one timing sample per 32 refreshes. Physical frame-time improvement is unmeasured.

The available older SystemUI APK identifies ChargerNowBarView.getBatteryProgressbar, its Lottie assets, exact APP_* progress precompositions and separate percentage and icon views. Charging translucency is applied only to the uniquely resolved progress precomposition of a clipped view that matches the glass sibling bounds. DZIF runtime still has to confirm that contract. Lottie assets and compositor profiles are unchanged.

Installer admission now waits for an attached hardware pre-draw with valid bounds. INSTALLER_GLASS_ADMISSION reports the actual gate, including remote configuration and compositor availability, without per-frame logs. Unmatched windows keep their native background.

The same SystemUI APK shows Compose's GraphicsLayer.clip, its implementation alpha field, NodeCoordinator.isAttached$1 and both outline routes. The controller uses these members to admit only actually clipped, matching rounded Brightness and Sound surfaces. ABI or geometry mismatches keep the native fill.

Run tools/collect-pr230-four-stages.sh in Termux. It uses four manually bounded stages, no recording or trace, and writes its archive to Download. Retest only QS transition performance, Brightness/Sound, charging progress and the Installer update prompt.
