# DESIGN
Direction: simple, dark-first, calm. One accent colour. Big touch targets. Plain words. Original artwork only.

## Colours (tokens)
bg #0B1620; surface #12212E; surfaceRaised #182B3A; outline #1F4B5C; accent #00D4F0; onAccent #04222A; textPrimary #E6F1F5; textSecondary #8FA6B2; success #4ADE80; warning #FBBF24; error #F87171.
Body text at least 4.5:1 contrast against its background. Never show a state by colour alone; pair it with an icon or a word.

## Shape and spacing
Corner radius 12 dp (phone), 6 px (PC). 1 dp outline in the outline colour. No shadows or blur. Spacing grid 8 dp or 8 px. Touch targets at least 48 dp.

## Type
Phone: system font, sizes 12, 14, 16, 20, 28. PC: Segoe UI Variable, 9, 10, 12, 16 pt. Sentence case everywhere.

## Icons
Own line icons, 2 px stroke, rounded caps, 24 dp. App icon: rounded gamepad outline with a small signal arc, accent on bg. Tray states: idle (grey outline), listening (accent outline), connected (accent filled), error (error colour with a dot), at 16, 20, 24 and 32 px.

## Controller canvas
Flat shapes; accent marks the active state; no per-frame effects (battery and heat). ABXY colours follow the standard Xbox convention. The diagnostics overlay is for developers only.

## Motion
Almost none: 150 ms fades for dialogs; nothing animated on the controller screen except pressed states.

## Words
Short and plain: 'Controller connected', 'Pair new device', 'Reconnecting'. Errors say what to do next.