import { typeName } from '../model/type-name'

export function TypeChip({ type }: { type: string }) {
  return (
    <span className="rounded-sm bg-neutral-bg px-2 py-0.5 text-(length:--font-size-label) leading-4 font-medium text-neutral-text">
      {typeName(type)}
    </span>
  )
}
