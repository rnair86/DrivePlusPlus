import js from '@eslint/js'
import { defineConfig } from 'eslint/config'
import tseslint from 'typescript-eslint'

// Import boundaries from section 4 of docs/system-design/front-end-system-design.md.
// A later block replaces this rule's options, so every block repeats the router ban.
// The rules match the import as written, so only one spelling of a path is allowed: no
// leading `/`, no `//`, no `.` after the start, and no `..` after a folder name.
const roundabout = {
  regex: '^/|//|./\\.(/|$)|^\\./\\.\\.(/|$)|(^|/)(?!\\.\\.?/)[^/]+/(.*/)?\\.\\.(/|$)',
  message: 'Write the shortest path: ./, ../ or @/ followed by folder names.',
}
const boundaries = (...patterns) => ({
  'no-restricted-imports': [
    'error',
    {
      paths: [{ name: 'react-router-dom', message: 'Import from react-router.' }],
      patterns: [roundabout, ...patterns],
    },
  ],
})

const inFeature = [
  {
    regex: '^@/features(/|$)',
    message: 'Use relative imports inside a feature; other features are off limits.',
  },
  { regex: '^@/app(/|$)', message: 'Features may not import from app.' },
]

// A file `depth` folders below the feature may climb `depth` times before it leaves it.
const leaves = (depth) => ({
  regex: `^(\\.\\./){${depth + 1},}`,
  message: 'This path leaves the feature.',
})

// Inside model/, a nested file may climb back up to model/ but no further.
const modelOnly = (nesting, extra = '') => {
  const up = nesting ? `|(\\.\\./){1,${nesting}}(?!\\.\\.|api(/|$)|ui(/|$))` : ''
  return {
    regex: `^(?!zod(/|$)|\\./(?!\\.\\.)${up}|@/shared/lib/${extra})`,
    message: 'model/ may import only zod, its own model files and shared/lib.',
  }
}

const apiOnly = { regex: '^((\\.\\./)+ui|@/shared/ui)(/|$)', message: 'api/ may not import ui.' }

// Files at the feature root, in a layer, and up to two folders inside a layer.
const featureBlocks = [0, 1, 2, 3].flatMap((depth) => {
  const at = (layer) => `src/features/*/${layer}${'*/'.repeat(Math.max(depth - 1, 0))}`
  const common = [...inFeature, leaves(depth)]
  if (depth === 0) {
    return [{ files: ['src/features/*/*.{ts,tsx}'], rules: boundaries(...common) }]
  }
  return [
    { files: [`${at('*/')}*.{ts,tsx}`], rules: boundaries(...common) },
    { files: [`${at('api/')}*.{ts,tsx}`], rules: boundaries(...common, apiOnly) },
    {
      files: [`${at('model/')}*.{ts,tsx}`],
      rules: boundaries(modelOnly(depth - 1), leaves(depth)),
    },
    {
      files: [`${at('model/')}*.test.ts`],
      rules: boundaries(modelOnly(depth - 1, '|vitest$'), leaves(depth)),
    },
  ]
})

export default defineConfig(
  { ignores: ['dist', 'src/shared/api/generated'] },
  js.configs.recommended,
  tseslint.configs.recommended,
  {
    files: ['**/*.{js,mjs}'],
    languageOptions: { globals: { console: 'readonly', URL: 'readonly' } },
  },
  { files: ['**/*.{ts,tsx,js,mjs}'], rules: boundaries() },
  // Deeper than the blocks below: the alias bans still hold.
  { files: ['src/features/**/*.{ts,tsx}'], rules: boundaries(...inFeature) },
  ...featureBlocks,
  {
    // The blocks above stop here, so deeper files are refused rather than left unchecked.
    files: ['src/features/*/*/*/*/*/**/*.{ts,tsx}'],
    rules: {
      'no-restricted-syntax': [
        'error',
        { selector: 'Program', message: 'Nest at most two folders inside a feature layer.' },
      ],
    },
  },
  {
    files: ['src/shared/**/*.{ts,tsx}'],
    rules: boundaries({
      regex: '^(@|(\\.\\./)+)/?(features|app)(/|$)',
      message: 'shared/ may import only shared/.',
    }),
  },
)
