export async function fetchHealth() {
  const response = await fetch('/api/health')
  return response
}

export async function fetchDynamic(path: string) {
  return fetch(path)
}

export const postForm = (data: FormData) => {
  return fetch('/api/forms', { method: 'POST', body: data })
}
