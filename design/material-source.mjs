// Bundle this adapter for offline previews. See DESIGN.md for the build command.
import {themeFromSourceColor, argbFromHex, hexFromArgb} from '@material/material-color-utilities'
window.materialRoles = (seed, light) => {
  const {schemes, palettes} = themeFromSourceColor(argbFromHex(seed))
  const scheme = light ? schemes.light : schemes.dark
  const tone = (palette, day, night) => palette.tone(light ? day : night)
  const values = {
    background: scheme.background,
    sidebar: tone(palettes.secondary, 95, 13),
    panel: tone(palettes.neutralVariant, 98, 19),
    separator: tone(palettes.neutralVariant, 89, 23),
    selection: tone(palettes.primary, 90, 25),
    text: scheme.onBackground, secondary: scheme.onSurfaceVariant,
    action: scheme.primary, 'on-action': scheme.onPrimary, focus: scheme.primary
  }
  return Object.fromEntries(Object.entries(values).map(([key,color])=>[key,hexFromArgb(color)]))
}
