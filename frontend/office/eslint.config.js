import js from '@eslint/js'
import { defineConfig } from 'eslint/config'
import tseslint from 'typescript-eslint'

// Import boundaries from section 4 of docs/system-design/front-end-system-design.md.
// A later block replaces this rule's options, so every block repeats the router ban.
const boundaries = (...patterns) => ({
  'no-restricted-imports': [
    'error',
    {
      paths: [{ name: 'react-router-dom', message: 'Import from react-router.' }],
      patterns,
    },
  ],
})

const inFeature = [
  {
    regex: '^@/features(/|$)',
    message: 'Use relative imports inside a feature; other features are off limits.',
  },
  { regex: '^@/app(/|$)', message: 'Features may not import from app.' },
  { regex: '^(\\.\\./){2,}', message: 'This path leaves the feature.' },
]

const modelOnly = (extra) => ({
  regex: `^(?!zod(/|$)|\\./(?!\\.\\.)|@/shared/lib/${extra})`,
  message: 'model/ may import only zod, its own model files and shared/lib.',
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
  { files: ['src/features/**/*.{ts,tsx}'], rules: boundaries(...inFeature) },
  {
    files: ['src/features/*/*.{ts,tsx}'],
    rules: boundaries(...inFeature, {
      regex: '^\\.\\./',
      message: 'This path leaves the feature.',
    }),
  },
  {
    files: ['src/features/*/model/**/*.{ts,tsx}'],
    rules: boundaries(modelOnly('')),
  },
  {
    files: ['src/features/*/model/**/*.test.ts'],
    rules: boundaries(modelOnly('|vitest$')),
  },
  {
    files: ['src/features/*/api/**/*.{ts,tsx}'],
    rules: boundaries(...inFeature, {
      regex: '^(\\.\\./ui|@/shared/ui)(/|$)',
      message: 'api/ may not import ui.',
    }),
  },
  {
    files: ['src/shared/**/*.{ts,tsx}'],
    rules: boundaries({
      regex: '^(@|(\\.\\./)+)/?(features|app)(/|$)',
      message: 'shared/ may import only shared/.',
    }),
  },
)
