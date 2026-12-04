export function startRun(source) {
  const start = performance.now();
  const id = crypto.randomUUID();
  const steps = [];
  return {
    id,
    event(phase, detail) {
      return { runId: id, source, phase, elapsedMs: Math.round(performance.now() - start), ...detail };
    },
    step(id, status = 'SUCCEEDED') {
      steps.push({ id, status });
    },
    finish(branch, status = 'SUCCEEDED') {
      return {
        id,
        source,
        status,
        branch,
        durationMs: Math.round(performance.now() - start),
        steps,
      };
    },
  };
}
