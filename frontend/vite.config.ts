import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// 개발 서버와 preview 서버 모두 /api를 백엔드로 넘긴다. Docker에서는 API_TARGET=http://backend:8080
const proxy = { '/api': process.env.API_TARGET ?? 'http://localhost:8080' }

export default defineConfig({
  plugins: [react()],
  server: { proxy },
  preview: { proxy },
})
