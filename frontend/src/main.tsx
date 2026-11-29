import { StrictMode, useEffect, useState } from 'react'
import { createRoot } from 'react-dom/client'
import type { components } from './api/schema'

type Health = components['schemas']['Health']

function App() {
  const [health, setHealth] = useState<string>('확인 중')

  useEffect(() => {
    fetch('/api/health')
      .then((res) => (res.ok ? (res.json() as Promise<Health>) : Promise.reject(new Error(`HTTP ${res.status}`))))
      .then((body) => setHealth(body.status))
      .catch((err: Error) => setHealth(`실패: ${err.message}`))
  }, [])

  return (
    <main>
      <h1>apply-log</h1>
      <p>서버 상태: {health}</p>
    </main>
  )
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
)
