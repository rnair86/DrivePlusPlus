// @vitest-environment node
import { ESLint } from 'eslint'
import { describe, expect, it } from 'vitest'

const eslint = new ESLint()

async function restricted(filePath: string, specifier: string) {
  const [result] = await eslint.lintText(`import '${specifier}'\n`, { filePath })
  return result.messages.some((message) => message.ruleId === 'no-restricted-imports')
}

describe('import boundaries', () => {
  it.each(['ui', 'api', 'model'])('refuses %s files nested three folders deep', async (layer) => {
    const lint = async (path: string) => {
      const [result] = await eslint.lintText('export {}\n', { filePath: path })
      return result.messages.map((message) => message.ruleId)
    }
    expect(await lint(`src/features/a/${layer}/x/y/z/f.ts`)).toContain('no-restricted-syntax')
    expect(await lint(`src/features/a/${layer}/x/y/f.ts`)).toEqual([])
  })

  it.each([
    ['src/features/students/model/a.ts', 'react'],
    ['src/features/students/model/a.ts', '@tanstack/react-query'],
    ['src/features/students/model/a.ts', 'react-router'],
    ['src/features/students/model/a.ts', '../api/queries'],
    ['src/features/students/model/a.ts', '../ui/page'],
    ['src/features/students/model/a.ts', 'vitest'],
    ['src/features/a/api/a.ts', '../ui/page'],
    ['src/features/a/api/a.ts', '../../b/api/queries'],
    ['src/features/a/api/a.ts', '@/features/b/api/queries'],
    ['src/features/a/ui/a.tsx', '@/features/b/api'],
    ['src/features/a/ui/a.tsx', '../../b/api'],
    ['src/features/a/ui/a.tsx', '@/app/router'],
    ['src/features/a/index.ts', '../b/api'],
    ['src/shared/lib/a.ts', '@/features/a/ui/page'],
    ['src/shared/lib/a.ts', '@/app/router'],
    ['src/shared/lib/a.ts', '../../features/a/ui/page'],
    ['src/features/a/ui/forms/x.tsx', '../../../b/api'],
    ['src/features/a/api/nested/x.ts', '../../ui/page'],
    ['src/features/a/model/nested/x.ts', '../../api/queries'],
    ['src/features/a/model/nested/x.ts', 'react'],
    ['src/features/a/ui/x/y/f.tsx', '../../../../b/api'],
    ['src/features/a/api/x/y/f.ts', '../../../ui/page'],
    ['src/features/a/model/x/y/f.ts', 'react'],
    ['src/features/a/ui/f.tsx', './../../b/api'],
    ['src/features/a/ui/f.tsx', '.././../b/api'],
    ['src/features/a/api/f.ts', './../ui/page'],
    ['src/shared/lib/a.ts', './../../features/a/ui/page'],
    ['src/features/a/model/a.ts', './sub/../../api/client'],
    ['src/features/a/model/a.ts', '././../api/queries'],
    ['src/features/a/model/nested/x.ts', '.././../ui/page'],
    ['src/features/a/ui/f.tsx', './sub/../../../b/api'],
    ['src/features/a/api/f.ts', '../model/../ui/page'],
    ['src/shared/lib/a.ts', '..//features/a/ui/page'],
    ['src/shared/lib/a.ts', '@/shared/../features/a/ui/page'],
    ['src/features/a/ui/f.tsx', '/src/features/b/api'],
    ['src/features/a/ui/f.tsx', './../api/queries'],
    ['src/features/a/ui/f.tsx', '..//../b/api'],
    ['src/app/a.tsx', 'react-router-dom'],
    ['src/features/a/ui/a.tsx', 'react-router-dom'],
    ['src/shared/lib/a.ts', 'react-router-dom'],
  ])('%s may not import %s', async (filePath, specifier) => {
    expect(await restricted(filePath, specifier)).toBe(true)
  })

  it.each([
    ['src/features/students/model/a.ts', 'zod'],
    ['src/features/students/model/a.ts', './rules'],
    ['src/features/students/model/a.ts', '@/shared/lib/dates'],
    ['src/features/students/model/a.test.ts', 'vitest'],
    ['src/features/a/api/a.ts', '../model/a'],
    ['src/features/a/api/a.ts', '@/shared/api/clients'],
    ['src/features/a/api/a.ts', '@tanstack/react-query'],
    ['src/features/a/ui/a.tsx', '../api/queries'],
    ['src/features/a/ui/a.tsx', '@/shared/ui/button'],
    ['src/features/a/ui/a.tsx', 'react'],
    ['src/shared/ui/a.tsx', '@/shared/lib/utils'],
    ['src/app/pages/a.tsx', '@/features/a/ui/page'],
    ['src/features/a/ui/forms/x.tsx', '../../api/queries'],
    ['src/features/a/api/nested/x.ts', '../../model/a'],
    ['src/features/a/model/nested/x.ts', '../rules'],
    ['src/features/a/ui/x/y/f.tsx', '../../../api/queries'],
    ['src/features/a/api/x/y/f.ts', '../../../model/a'],
    ['src/features/a/model/x/y/f.ts', '../../rules'],
  ])('%s may import %s', async (filePath, specifier) => {
    expect(await restricted(filePath, specifier)).toBe(false)
  })
})
