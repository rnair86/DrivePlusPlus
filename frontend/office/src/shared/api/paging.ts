export const PAGE_SIZE = 50

export const nextPage = (last: { totalElements: number }, _pages: unknown, page: number) =>
  (page + 1) * PAGE_SIZE < last.totalElements ? page + 1 : undefined

/**
 * A row added between two requests can push an item onto the next page too: list it once.
 * `moved` says the totals of the pages differ, so a row may also have been skipped.
 */
export const joinPages =
  <K extends string>(key: K) =>
  <T extends Record<K, string>>({ pages }: { pages: { items: T[]; totalElements: number }[] }) => ({
    items: [
      ...new Map(pages.flatMap((page) => page.items).map((item) => [item[key], item])).values(),
    ],
    moved: pages.some((page) => page.totalElements !== pages[0]?.totalElements),
  })
