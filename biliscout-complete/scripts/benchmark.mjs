import { performance } from 'node:perf_hooks'
import assert from 'node:assert/strict'

const [origin = 'http://127.0.0.1:8080', id, countArg = '300', threadsArg = '20'] = process.argv.slice(2)
const count = Number(countArg)
const threads = Number(threadsArg)
assert(/^\d+$/.test(id ?? '') && Number.isInteger(count) && count > 0 && count <= 10000
  && Number.isInteger(threads) && threads > 0 && threads <= 100, 'node scripts/benchmark.mjs [origin] <task ID> [requests] [concurrency]')
const base = new URL(origin)
assert(['127.0.0.1', 'localhost', '[::1]'].includes(base.hostname), 'Benchmark expects the local instance.')

for (const path of ['/api/tasks', '/api/tasks/' + id + '/report']) {
  const url = new URL(path, base)
  const warmup = await fetch(url)
  assert.equal(warmup.status, 200, path)
  await warmup.json()
  const times = []
  let next = 0
  const start = performance.now()
  await Promise.all(Array.from({ length: threads }, async () => {
    while (next++ < count) {
      const sent = performance.now()
      const response = await fetch(url, { signal: AbortSignal.timeout(10000) })
      assert.equal(response.status, 200)
      assert.equal((await response.json()).code, 0)
      times.push(performance.now() - sent)
    }
  }))
  const elapsed = performance.now() - start
  times.sort((a, b) => a - b)
  const percentile = p => Number(times[Math.ceil(times.length * p) - 1].toFixed(2))
  console.log(JSON.stringify({ path, requests: count, concurrency: threads,
    p50Ms: percentile(.5), p95Ms: percentile(.95), p99Ms: percentile(.99),
    requestsPerSecond: Number((count * 1000 / elapsed).toFixed(1)) }))
}
