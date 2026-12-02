import { StrictMode, useEffect, useState } from 'react'
import { createRoot } from 'react-dom/client'
import type { components } from './api/schema'
// 글꼴은 설치 여부와 상관없이 같게 보이도록 앱에 묶어 둔다 (README "글꼴")
import 'pretendard/dist/web/static/Pretendard-Regular.css'
import 'pretendard/dist/web/static/Pretendard-Medium.css'
import 'pretendard/dist/web/static/Pretendard-SemiBold.css'
import 'pretendard/dist/web/static/Pretendard-Bold.css'
import './index.css'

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
