import { useEffect, useState } from 'react'

type HealthResponse = { status: string }
type HealthState = 'loading' | 'healthy' | 'unavailable'

const MESSAGES: Record<HealthState, string> = {
  loading: 'Checking backend...',
  healthy: 'Backend is healthy',
  unavailable: 'Backend is unavailable',
}

async function fetchHealthState(): Promise<HealthState> {
  try {
    const response = await fetch('/api/health')
    if (!response.ok) return 'unavailable'
    const body = (await response.json()) as HealthResponse
    return body.status === 'UP' ? 'healthy' : 'unavailable'
  } catch {
    return 'unavailable'
  }
}

export default function HealthPage() {
  const [state, setState] = useState<HealthState>('loading')

  useEffect(() => {
    let active = true
    fetchHealthState().then((result) => {
      if (active) setState(result)
    })
    return () => {
      active = false
    }
  }, [])

  return <p role="status">{MESSAGES[state]}</p>
}
