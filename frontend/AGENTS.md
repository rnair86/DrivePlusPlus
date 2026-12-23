# Front-end rules

Full design: [front-end system design](../docs/system-design/front-end-system-design.md). Visual design: [DESIGN.md](../docs/design/DESIGN.md).

## Rules

1. Read this document's section for your task, then the `students` feature. Copy its shape.
2. Work on one screen or one operation per ticket (1 to 3 points). The ticket names the files, the matrix rows and the reference file.
3. Do not add dependencies, change versions, or edit `shared/api/generated` or `eslint.config.js`.
4. A task is done only when `pnpm lint`, `pnpm typecheck`, `pnpm test` and `pnpm build` pass. Never skip or delete a failing test, and never use `any`, `as never` or `@ts-ignore` to silence an error.
5. If the API cannot provide something, stop and report it. Do not invent endpoints or fields.

## Known traps

| Wrong | Right |
|---|---|
| `import ... from 'react-router-dom'` | `react-router`; `RouterProvider` from `react-router/dom` |
| `useReactTable`, `getCoreRowModel` | `useTable`, `tableFeatures` |
| `tailwind.config.js`, `@tailwind base` | `@import "tailwindcss"` and `@theme` |
| `.dark` class | `[data-mode="dark"]` |
| `bg-accent` for the brand colour | `bg-primary` |
| `z.string().email()` | `z.email()` |
| `cacheTime`, `isLoading` for first load | `gcTime`, `isPending` |
| `rest.get(...)`, `from 'msw'` handlers | `http.get(...)` from `msw/http` |
| `useEffect` + `fetch` | a TanStack Query hook |
| `new Date('2026-07-12')` | the date helpers in `shared/lib` |
| Showing `error.detail` | the status and code mapping |
| MSW `onUnhandledRequest` | `onUnhandledFrame` |
| `--spacing-md` and similar in `@theme` | `--space-*` variables; `--spacing-*` also changes `max-w-md` |

Review model-written changes for authentication, money and permissions with a stronger model or by hand.

## Runtime

Scripts run under Bun (`bun --bun`). These run on Node instead:

| Script | Reason |
|---|---|
| `test` | jsdom 31 calls `undici.interceptors.decompress`, which Bun 1.4.5's built-in `undici` does not have |
| `e2e` | Playwright has not been verified under Bun |
