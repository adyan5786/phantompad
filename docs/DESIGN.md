# DESIGN
Direction: simple, dark-first, calm. One accent colour. Big touch targets. Plain words. Original artwork only.

## Colours (tokens)
bg #101112; surface #17181a; surfaceRaised #1f2124; line #2c2e32; textPrimary #edebe6; textSecondary #a29f98; textMuted #85827c; accent #dc2626 (fills only, text on accent #ffffff, 4.8:1); success #86c58a; warning #e3ad45; errorText #ff8a84 (red text on the dark background uses this lighter tone to pass contrast).

## Shape and spacing
Corner radius 12 dp (phone), 6 px (PC). 1 dp outline in the outline colour. No shadows or blur. Spacing grid 8 dp or 8 px. Touch targets at least 48 dp.

## Type
Phone: bundled `Geist` and `Geist Mono`, sizes 12, 14, 16, 20, 28. PC: bundled `Geist` and `Geist Mono`, 9, 10, 12, 16 pt (P12.0). Sentence case everywhere.

## Icons
Own line icons, 2 px stroke, rounded caps, 24 dp. App icon: rounded gamepad outline with a small signal arc, accent on bg. Tray states: idle (grey outline), listening (accent outline), connected (accent filled), error (error colour with a dot), at 16, 20, 24 and 32 px.

## Controller canvas
Flat shapes; accent marks the active state; no per-frame effects (battery and heat). ABXY colours follow the standard Xbox convention. The diagnostics overlay is for developers only.

## Motion
Almost none: 150 ms fades for dialogs; nothing animated on the controller screen except pressed states.

## Words
Short and plain: 'Controller connected', 'Pair new device', 'Reconnecting'. Errors say what to do next.