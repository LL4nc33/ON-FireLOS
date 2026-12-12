# ON-FireLOS design

One look for the system and its apps, light and dark alike. It takes the
best of two worlds and keeps what already works in the gallery and the browser:

- from **Samsung One UI**: large titles at the top of a screen that shrink to a
  normal bar on scrolling, so the controls sit in the lower half where the
  thumbs are; content in rounded cards;
- from **Google Material You**: surfaces tinted with the accent rather than
  plain grey, generous rounded shapes, the accent used sparingly - for what is
  active or can be acted on, not as large fills;
- from ON-FireLOS itself: flat bars that lie on the content's own background,
  no colour blocks and no shadows under them; actions that float in pills.

## Colours

The accent comes from the logo and is the only colour of its own. Every
surface is derived from it by a small tint.

| Token | Light | Dark | Use |
|---|---|---|---|
| accent | `#2E521D` | `#8AA366` | what is active: selected tab, switch, slider, link, primary button |
| background | `#F6F8F3` | `#1A1C18` | window, lists, bars (flat, the same as the content) |
| surface | `#FFFFFF` | `#24271F` | floating things: dialogs, menus, cards, pills |
| surface variant | `#E8ECE3` | `#2F332B` | search fields, chips, the pressed state of a row |
| on background | `#DE1B1D19` | `#E4E6DD` | text, icons |
| on background, quiet | 60% of the above | 60% | secondary text, inactive icons |

One dark tone for every app: `#1A1C18`. No pure black except behind full-
screen video and photos in the full-screen player, and the screen savers
while charging (clock and ON-FireAI).

## Shapes

| Element | Radius |
|---|---|
| dialog, bottom sheet | 28dp |
| card, panel | 20dp |
| menu, popup | 16dp |
| button, pill, chip, search field, toast | fully round |
| thumbnail in a list | 12dp |

## Elevation

Bars have none: they share the background. Only what floats casts a soft
shadow - dialogs, menus, pills, the floating action button.

## Type

Roboto as the system's. Bar titles in medium weight. A screen's top level
opens with a large title (One UI style, 34sp, regular weight) above its
search bar; on scrolling the title moves away and fades while the search bar
stays at the top. Screens deeper down open the same way with their own name,
under a slim bar with the back arrow whose small title fades in once the large
one has gone; a screen's main switch lies under the title as a pill in the
cards' column (the accent when on, the surface variant when off) and stays at
the top. Screens that are not a list of settings keep the normal bar. Inside a card, a fine line separates two items (inset 20dp, the text colour
at 10%). A setting's current value is in the accent, a description in the
secondary text colour. A page shows all its settings - nothing hidden behind
"Advanced" - grouped on cards by topic, with a card of related pages at its end
where they help.

## Behaviour

One design is also one way of using it: the same gesture does the same thing
in every app.

- **Sections side by side** - where an app's sections sit in a navigation
  rail (gallery, clock), a sideways swipe over a section's top level goes to
  the next one in the rail: towards the left the one below, towards the right
  the one above. The page follows the finger, the next one slides in from
  that side, the rail's pill moves along; without a section on that side the
  page gives a little and springs back. Inside an album or a photo a sideways
  swipe stays what it is there - the next picture.
- **Bars** - the navigation bar takes the page's colour, with dark buttons
  in light mode (music keeps a dark one under its dark mini player); a bar's
  icons are in the "on background" tone, never white on a light bar.
- **Swiping up on the home screen** - one gesture, one place: a swipe up
  from the navigation bar opens the app switcher, a swipe up anywhere else on
  the home screen opens all apps. Neither runs on into the other, however
  far the finger goes.

## Where it is set

1. **System layer** - `device/amazon/suez/overlay/frameworks/base/core/res`:
   the framework's colours, shapes and elevations, which every app built on
   the Material or DeviceDefault themes inherits (the dialog and button radii
   come from `vendor/lineage`'s overlay, see below).
2. **System UI** - quick settings, notifications, power menu, volume dialog.
3. **Apps** - where an app sets colours or shapes of its own (a coloured
   toolbar, an accent fill), it is brought to the tokens above one by one.

Done: the system layer (colours, dialog, button and menu shapes, flat bars),
the gallery and the browser, and Settings, clock, calculator, recorder,
AudioFX, contacts, files, calendar, music and the system updater, and System UI
(quick settings and its edit screen, notifications, power menu, volume
dialog), and the launcher: all apps as a sheet on the background (28dp
corners, a handle, under the status bar, which keeps the wallpaper's icons)
with the search as a pill, names on up to two lines, the initials beside
the scroll bar (a touch on one leads to it) and "Frequently used" on a card
- the apps used longest in the last 14 days, from the system's usage
statistics on the device; its widget list and its menus (surface colour,
16dp, no arrow tip) light or dark as the system is set, no longer after the
wallpaper. The dialog and button radii are set in `vendor/lineage`'s overlay,
which comes before the device's. Large titles are on Settings' home screen,
the contact list, the top level of each place in Files and the system updates, not on screens
that are all controls (calculator, recorder) or tabbed media (music). The
clock has its tabs in a navigation rail on the left like the gallery and
the weather under its clock. The settings screens of the bundled apps lie on
Settings' cards too. Open: light bars for apps outside this list. The state
of each is in STATUS.md.
