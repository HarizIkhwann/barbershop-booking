import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    // In production Spring Boot serves the page, so only the dev server needs this.
    proxy: { '/api': process.env.API_URL ?? 'http://localhost:8080' },
  },
})
