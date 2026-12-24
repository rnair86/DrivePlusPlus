import type { components } from '@/shared/api/generated/course'
import { formatMoney } from '@/shared/lib/money'

type Course = components['schemas']['CourseResponse']

const typeName = (type: string) => type.charAt(0) + type.slice(1).toLowerCase()

export function CourseOptions({
  courses,
  selected,
  onSelect,
}: {
  courses: Course[]
  selected: string | null
  onSelect: (courseId: string) => void
}) {
  return (
    <div className="flex flex-col gap-2">
      {courses.map((course) => (
        <label
          key={course.id}
          className="flex cursor-pointer items-center gap-3 rounded-lg border bg-surface px-4 py-3 hover:bg-surface-muted has-checked:border-primary has-checked:bg-primary-subtle has-checked:text-on-primary-subtle"
        >
          <input
            type="radio"
            name="course"
            value={course.id}
            checked={selected === course.id}
            onChange={() => onSelect(course.id)}
            className="size-4 shrink-0 accent-primary"
          />
          <span className="flex min-w-0 flex-1 flex-wrap items-center justify-between gap-x-6 gap-y-1">
            <span className="flex min-w-0 flex-col wrap-anywhere">
              <span className="flex flex-wrap items-center gap-2">
                <span className="font-semibold">{course.title}</span>
                <span className="rounded-sm bg-neutral-bg px-2 py-0.5 text-(length:--font-size-label) leading-4 font-medium text-neutral-text">
                  {typeName(course.courseType)}
                </span>
              </span>
              <span className="text-xs">{course.description}</span>
            </span>
            <span className="flex items-center gap-6 tabular-nums">
              <span className="text-xs">
                {course.durationHours} {course.durationHours === 1 ? 'hour' : 'hours'}
              </span>
              <span className="min-w-20 text-right font-semibold">{formatMoney(course.price)}</span>
            </span>
          </span>
        </label>
      ))}
    </div>
  )
}
