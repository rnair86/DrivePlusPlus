---
name: "Drive Plus Plus - Calm and Efficient"
description: "Design system for Drive Plus Plus, a driving school management platform. Light and dark from the start, themeable through semantic tokens."
---

## Overview

Drive Plus Plus is a working tool for a driving school. Office staff use it all day to register students, run courses and keep the schedule; students and instructors will later use it on their phones.

The interface is calm and efficient: neutral surfaces, one accent colour, dense but readable tables, and no decoration that does not carry information.

Principles:

1. **Data first.** Records and their state are the most prominent thing on a screen.
2. **One primary action per view.** Everything else is visibly secondary.
3. **Colour carries meaning.** The accent marks what can be acted on; status colours mark state.
4. **Same pattern, same place.** Lists, records and forms look and behave alike in every area.

## Theming

Components never use raw colour, font or radius values. They use semantic tokens, and a theme supplies the values.

| Setting | Values | Default | Changes |
|---|---|---|---|
| Theme (`data-theme`) | `default`, later others | `default` | Colours, fonts, corner radius |
| Mode (`data-mode`) | `light`, `dark` | follows the system | Colours |
| Density (`data-density`) | `compact`, `comfortable` | `compact` for office | Control height, row height, padding |

Rules:

- Tokens are CSS custom properties set on the root element, for example `--color-primary`.
- The mode control offers Light, Dark and System. The choice is saved in the browser and applied before first paint, so the page does not flash the wrong mode.
- A theme must define every colour token for both modes and pass the contrast rules below.
- A theme does not change page structure, component behaviour or wording.

## Colors

One teal accent on cool neutrals. Status colours are reserved for state and validation.

| Token | Use |
|---|---|
| `background` | Page canvas |
| `surface` | Cards, tables, navigation |
| `surface-muted` | Table headers, hover rows, disabled fields |
| `surface-overlay` | Dialogs, menus, toasts |
| `text`, `text-muted` | Main and secondary text |
| `border` | Dividers and card outlines (decorative) |
| `border-strong` | Input and control outlines |
| `primary`, `on-primary`, `primary-hover` | Primary action, links, focus ring |
| `primary-subtle`, `on-primary-subtle` | Selected navigation item and row |
| `danger`, `on-danger` | Destructive buttons |
| `success`, `warning`, `error`, `info`, `neutral` (each `-bg` and `-text`) | Status badges, banners, validation |

```yaml
colors:
  light:
    background: "#F6F7F8"
    surface: "#FFFFFF"
    surface-muted: "#EEF1F3"
    surface-overlay: "#FFFFFF"
    text: "#17202A"
    text-muted: "#4A5563"
    border: "#D5DAE0"
    border-strong: "#737E8C"
    primary: "#0F6466"
    on-primary: "#FFFFFF"
    primary-hover: "#0B5052"
    primary-subtle: "#DDEFEF"
    on-primary-subtle: "#073B3C"
    danger: "#B3261E"
    on-danger: "#FFFFFF"
    success-bg: "#E7F5EC"
    success-text: "#17663A"
    warning-bg: "#FFF4DB"
    warning-text: "#855000"
    error-bg: "#FDE8E7"
    error-text: "#A8201A"
    info-bg: "#E6EFFB"
    info-text: "#1D4E89"
    neutral-bg: "#EEF1F3"
    neutral-text: "#4A5563"
  dark:
    background: "#111417"
    surface: "#191D22"
    surface-muted: "#22272E"
    surface-overlay: "#262C34"
    text: "#E6E9ED"
    text-muted: "#A9B2BD"
    border: "#323942"
    border-strong: "#707B88"
    primary: "#6CC7C8"
    on-primary: "#06302F"
    primary-hover: "#8AD6D7"
    primary-subtle: "#163B3C"
    on-primary-subtle: "#BDEBEC"
    danger: "#FFB1AA"
    on-danger: "#4A0B08"
    success-bg: "#12301F"
    success-text: "#8FDCAA"
    warning-bg: "#35280B"
    warning-text: "#F5C76B"
    error-bg: "#3A1614"
    error-text: "#FFB1AA"
    info-bg: "#14263D"
    info-text: "#A5C8F5"
    neutral-bg: "#262C34"
    neutral-text: "#B6BEC8"
```

Contrast rules (WCAG 2.2 AA): text at least 4.5:1 against its background; control outlines and focus rings at least 3:1.

## Typography

**IBM Plex Sans** for everything, which stays clear at small sizes in tables. **JetBrains Mono** for record IDs and reference numbers only. Numbers in tables use tabular figures and are right-aligned.

```yaml
typography:
  headline-lg: { fontFamily: "IBM Plex Sans", fontSize: 24px, fontWeight: 600, lineHeight: 32px }
  headline-md: { fontFamily: "IBM Plex Sans", fontSize: 20px, fontWeight: 600, lineHeight: 28px }
  title:       { fontFamily: "IBM Plex Sans", fontSize: 16px, fontWeight: 600, lineHeight: 24px }
  body-lg:     { fontFamily: "IBM Plex Sans", fontSize: 16px, fontWeight: 400, lineHeight: 24px }
  body-md:     { fontFamily: "IBM Plex Sans", fontSize: 14px, fontWeight: 400, lineHeight: 20px }
  body-sm:     { fontFamily: "IBM Plex Sans", fontSize: 12px, fontWeight: 400, lineHeight: 16px }
  label:       { fontFamily: "IBM Plex Sans", fontSize: 13px, fontWeight: 500, lineHeight: 16px }
  mono-sm:     { fontFamily: "JetBrains Mono", fontSize: 12px, fontWeight: 400, lineHeight: 16px }
```

`body-md` is the default in compact density and `body-lg` in comfortable density. Text inputs on phones are at least 16px.

## Layout

- **App shell (office):** fixed left navigation (240px), top bar with page title, mode control and account menu, then content. Search belongs to each list, not the top bar.
- **List page:** title and primary action, filter row, table, pagination.
- **Record page:** header with name and status, then sections (profile, classes, appointments, tests, invoices).
- **Form page:** single column, at most 560px wide, actions at the bottom left.
- **Multi-step task:** step indicator above a form page; earlier answers stay when going back.

| Width | Behaviour |
|---|---|
| 1200px and up | Full navigation |
| 768px to 1199px | Navigation collapses to icons with tooltips |
| Under 768px | Navigation moves to a drawer; table rows become stacked cards |

## Spacing

A 4px grid.

```yaml
spacing:
  xs: 4px
  sm: 8px
  md: 12px
  lg: 16px
  xl: 24px
  2xl: 32px
  3xl: 48px
density:
  compact:     { control-height: 32px, row-height: 40px, card-padding: 16px }
  comfortable: { control-height: 44px, row-height: 56px, card-padding: 20px }
```

Page padding is 24px on desktop and 16px on phones. Related fields sit 12px apart and sections 32px apart.

## Elevation and Depth

Depth comes from surface tone and hairline borders. Shadows are only for things that float.

| Level | Used for | Light | Dark |
|---|---|---|---|
| 0 | Page canvas | `background` | `background` |
| 1 | Cards, tables, navigation | `surface` with 1px `border` | same |
| 2 | Menus, popovers, toasts | `surface-overlay`, `0 4px 12px rgb(0 0 0 / 0.10)` | `surface-overlay` with 1px `border` |
| 3 | Dialogs | `surface-overlay`, `0 12px 32px rgb(0 0 0 / 0.18)`, scrim `rgb(0 0 0 / 0.45)` | `surface-overlay` with 1px `border`, scrim `rgb(0 0 0 / 0.65)` |

## Shapes

```yaml
rounded:
  sm: 4px      # badges, checkboxes
  md: 6px      # buttons, inputs, menus
  lg: 8px      # cards, dialogs
  full: 9999px # avatars only
```

Borders are 1px. The focus ring is 2px `primary` with a 2px offset.

## Micro-interactions

```yaml
motion:
  state:  { duration: 100ms, easing: ease-out }                      # hover, press, focus colour
  enter:  { duration: 180ms, easing: "cubic-bezier(0.2, 0, 0, 1)" }  # menus, dialogs, toasts
  exit:   { duration: 120ms, easing: "cubic-bezier(0.3, 0, 1, 1)" }
```

| Moment | Behaviour |
|---|---|
| Hover on a row or button | Background changes; nothing moves |
| Submit | Button shows a spinner, keeps its width and ignores repeat clicks |
| Success | Toast naming what happened, gone after 5 seconds, paused on hover |
| Validation | Field is checked on leaving it and again on submit; focus goes to the first error |
| Loading | Skeleton rows after 300ms; no full-page spinner |
| Background work | For example "Invoice is being created", updating in place when ready |
| Mode switch | Instant, no cross-fade |

With `prefers-reduced-motion`, movement is removed and only colour and opacity change. Nothing loops except progress indicators.

## Components

Heights follow the density setting. Every interactive component has default, hover, focus, pressed and disabled states.

### Buttons

| Style | Appearance | Use |
|---|---|---|
| Primary | `primary` fill, `on-primary` text | The one main action of a view |
| Secondary | `surface` fill, `border-strong` outline | Other actions |
| Quiet | No fill or outline, `primary` text | Row and toolbar actions |
| Danger | `danger` fill, `on-danger` text | Confirming a destructive action |

Icon-only buttons have an accessible name and a tooltip.

### Form controls

- Label above the field, always visible. Placeholders show a format, never the label.
- Optional fields are marked "(optional)"; required fields are not marked.
- `surface` fill with `border-strong` outline. Errors turn the outline and message `error-text`, with an icon.
- Select for up to about 10 choices; searchable combobox beyond that, such as picking a student.
- Date fields accept typing as well as a picker.

### Table

- Header on `surface-muted`, rows separated by `border`, no zebra striping.
- Whole row opens the record; the name is a real link for keyboard users.
- Selected row uses `primary-subtle`.
- Show names, never raw IDs.

### Status badge

`sm` radius, `label` text, status background and text pair. The word always appears; colour is never the only signal.

| Tone | Statuses |
|---|---|
| success | Active (account, enrolment), Paid, Pass, Held, Sent |
| info | Confirmed, Rescheduled, Scheduled, In progress, Planned |
| warning | Pending, Suspended, No show, Deferred, Uncertain |
| error | Overdue, Fail, Failed |
| neutral | Completed, Cancelled, Withdrawn, Archived, Suppressed, Expired, Claimed, Learner, Provisional, Full, Inactive (course) |

### Banner and toast

- **Banner:** stays in the page for something that needs attention; status pair, icon, one sentence, optional action.
- **Toast:** confirms a finished action. Errors that need a fix are never toasts.

### Card

`surface`, 1px `border`, `lg` radius, a `title` heading and at most one action in the header. Cards are not nested.

### Dialog

For confirmations and short forms only. The title names the action, the confirm button repeats the verb, and Escape or Cancel closes it.

### Navigation

Items have an icon and a label. The current item uses `primary-subtle` with `on-primary-subtle`. Tabs within a record use an underline in `primary`.

### Step indicator

Numbered steps with labels; done steps show a check, the current step is `primary`.

### Empty, loading and error blocks

Each states what happened and offers the next action, placed where the data would have been.

### Icons

One outline set (Lucide), 16px in compact and 20px in comfortable density.

## Voice and Content

Plain, factual and direct. Staff should understand a message without stopping to interpret it.

- Sentence case everywhere, including buttons and titles.
- Buttons name the action: "Register student", "Enrol student", "Record payment". Not "Submit" or "OK".
- Use the same word for the same thing: student, instructor, course, batch (a scheduled run of a course), appointment (a one-to-one lesson), test, invoice.
- No exclamation marks, jargon or blame.

| Situation | Write |
|---|---|
| Empty list | "No students yet. Register the first one." |
| Field error | "Enter a guardian contact. Students under 18 need one." |
| Failure | "The student was not saved. Check your connection and try again." |
| Success | "Priya Shah enrolled in the July batch." |
| Confirmation | "Cancel this appointment? The student and instructor will be notified." |

Dates read "12 Jul 2026" and times follow the user's locale. Money always shows the currency symbol and two decimals.

## Accessibility

- WCAG 2.2 AA in both modes and every theme.
- Everything works with the keyboard, with a visible focus ring.
- Targets are at least 24px in compact density and 44px in comfortable density.
- Errors and status updates are announced to screen readers.
