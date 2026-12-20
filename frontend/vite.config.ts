import { configDefaults, defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'

// O SPA fala com a API por `/api` na mesma origem em produção; em dev, o proxy evita CORS e
// problema de cookie entre portas (docs/arquitetura/visao-geral.md).
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5174,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: false,
      },
    },
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: './src/test/setup.ts',
    include: ['src/**/*.test.{ts,tsx}'],
    exclude: [...configDefaults.exclude],
  },
})
