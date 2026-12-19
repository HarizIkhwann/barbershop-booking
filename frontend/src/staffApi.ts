/** Requests made with the staff session cookie. Writes must send the CSRF cookie's token back in a header. */
const token = () => /(?:^|;\s*)XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1]

/** Removes something. Like every write it sends the CSRF token back. */
export async function staffDelete(path: string) {
  if (!token()) await fetch('/api/staff/demo')
  return fetch(path, { method: 'DELETE', headers: { 'X-XSRF-TOKEN': decodeURIComponent(token() ?? '') } })
}

export async function staffPost(path: string, body?: URLSearchParams | object) {
  // Logging in or out drops the token; any request brings a new one.
  if (!token()) await fetch('/api/staff/demo')
  const form = body instanceof URLSearchParams
  return fetch(path, {
    method: 'POST',
    headers: {
      'X-XSRF-TOKEN': decodeURIComponent(token() ?? ''),
      ...(body && !form ? { 'Content-Type': 'application/json' } : {}),
    },
    body: form ? body : body && JSON.stringify(body),
  })
}

/** Replaces something. Like every write it sends the CSRF token back. */
export async function staffPut(path: string, body: object) {
  if (!token()) await fetch('/api/staff/demo')
  return fetch(path, {
    method: 'PUT',
    headers: { 'X-XSRF-TOKEN': decodeURIComponent(token() ?? ''), 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
}
