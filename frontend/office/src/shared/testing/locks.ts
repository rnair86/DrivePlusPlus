// jsdom has no Web Locks. Exclusive, queued and not reentrant, like the browser's.
const queues = new Map<string, Promise<unknown>>()

export const locks = {
  request<T>(name: string, run: () => Promise<T>): Promise<T> {
    const result = (queues.get(name) ?? Promise.resolve()).then(run)
    queues.set(
      name,
      result.catch(() => {}),
    )
    return result
  },
}

export function installLocks() {
  queues.clear()
  Object.defineProperty(navigator, 'locks', { configurable: true, value: locks })
}
