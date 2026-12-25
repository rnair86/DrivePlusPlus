import type { MouseEvent } from 'react'

/** Whether a click on a row should open its record. */
export function opensRow(event: MouseEvent) {
  // A click on a link acts on its own.
  if ((event.target as Element).closest('a, button')) return false
  // Meant for a new tab or a range: the name link does that, the row must not navigate here.
  if (event.ctrlKey || event.metaKey || event.shiftKey) return false
  // Selecting text is not opening.
  return !window.getSelection()?.toString()
}
