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
