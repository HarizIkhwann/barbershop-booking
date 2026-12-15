export type Service = { id: number; name: string; durationMin: number; priceSen: number }
export type Barber = { id: number; displayName: string }

export class ApiError extends Error {
  status: number

  constructor(path: string, status: number) {
    super(`${path} returned ${status}`)
    this.status = status
  }
}

export async function getJson<T>(path: string, signal?: AbortSignal): Promise<T> {
  const response = await fetch(path, { signal })
  if (!response.ok) throw new ApiError(path, response.status)
  return response.json() as Promise<T>
}

/** Sends JSON and returns the status with whatever JSON came back, so callers can read error codes. */
export async function postJson<T = { code?: string }>(
  path: string,
  body: unknown,
): Promise<{ status: number; ok: boolean; body: T | undefined }> {
  const response = await fetch(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
  const parsed = (await response.json().catch(() => undefined)) as T | undefined
  return { status: response.status, ok: response.ok, body: parsed }
}
