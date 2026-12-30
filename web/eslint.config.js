import js from '@eslint/js'
import reactHooks from 'eslint-plugin-react-hooks'
import tseslint from 'typescript-eslint'

export default tseslint.config(
  { ignores: ['dist', 'node_modules'] },
  js.configs.recommended,
  tseslint.configs.recommended,
  reactHooks.configs.flat.recommended,
  {
    // three.js objects (camera, renderer, meshes) are made to be changed in place, every frame.
    files: ['src/scene/**'],
    rules: { 'react-hooks/immutability': 'off' },
  },
)
