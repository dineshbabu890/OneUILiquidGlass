# DZIF clock coverage

Static admission is based on the SystemUI and AOD binaries from DZIF. The physical cells are pending. A display-list draw marker does not confirm placement or appearance.

| Family or scene | Evidence | Preview behavior |
| --- | --- | --- |
| Standard horizontal digital, default/fixed/variable font | AOD `common_layout_digital_clock_horizontal.xml` time slots, `DigitalHorizontalClockView`, `NonePaddingTextView.onDraw` | Native glyph fill eligible. The renderer reads the selected native Paint, so font choice and width stay native. Per-font and locale checks pending. |
| Horizontal stretch; digital vertical/stacked | Same widget in both stock layouts. Horizontal passes five slots to the OEM axis converter. Vertical passes its own four slots. | Native glyph fill eligible for each visible time slot. Adaptive preset eligible when OEM stretch policy admits the round variant. |
| Horizontal HMS and typography | Distinct resources with time slots and separators using the same widget | Eligible when the owner and draw contract match. Date, weather and AM/PM stay native. |
| Standard `ClockTextView` | `TextView.onDraw` owns the foreground and may draw through a separate shadow pass | Geometry diagnostic only for identified time slots under an admitted owner. |
| Native gradient, stroked path, Samsung combined blur | Native foreground and/or independent blur host | Native output. Debug outline may be available. |
| Analog, world/dual, module, calendar, ClockFace, animated/GL, AR emoji | Separate provider or renderer ownership, including themed, world, and preview extensions. Calendar follows `updateCalendarImage` and may use an image. | Native output. |
| Static primary lock image | `ImageEngine.drawFrameOnCanvas`, `ImageSource.getSupplier`, `IntelligentCropHelper` | App-side material is eligible with the native image transform and current surface dimensions. |
| Live, multipack, gradient service, video, depth/plugin, media scene, AOD/doze, crossfade/alpha transitions, editor preview, external and cover displays | Different source or lifecycle contract | Native output. The editor remains available for choosing the Samsung font and setting its native geometry. |

The adaptive switch draws OULG Adaptive Clock (Inter-derived, OFL) on the stock stretch family 0/800–805, through the 804/805 HEGT contract; native heights, weight and expansion are kept. See [the retest](physical-retest.md).

A Samsung palette shader no longer excludes the clock. `ClockNonePaddingTextView.onDraw` draws a shadow pass with the shader removed and then the body pass with the shader restored; only the body pass receives fill or glass, matched by the shader identity captured at the widget entry. The shadow pass stays native.
