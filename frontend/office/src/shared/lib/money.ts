export const currency = import.meta.env.VITE_CURRENCY || 'USD'

const formatter = new Intl.NumberFormat(undefined, {
  style: 'currency',
  currency,
  minimumFractionDigits: 2,
  maximumFractionDigits: 2,
})

export function formatMoney(amount: number): string {
  return formatter.format(amount)
}
