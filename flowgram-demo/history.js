async function historyRequest(url, { method = 'GET', signal } = {}) {
  const response = await fetch(url, { method, signal, cache: 'no-store' });
  if (!response.ok) throw new Error('Shared history request failed.');
  if (response.status !== 204) return response.json();
}

export async function loadSharedHistory(base, signal) {
  const records = await historyRequest(base, { signal });
  return records.map((record) => ({ ...record, photoUrl: `${base}/${record.id}/photo` }));
}

export async function loadSharedDetail(base, id, signal) {
  const { summary, analysis, browser } = await historyRequest(`${base}/${id}`, { signal });
  return {
    ...summary,
    photoUrl: `${base}/${id}/photo`,
    durationMs: browser?.run?.durationMs ?? summary.durationMs,
    match: analysis.match,
    workflow: analysis.workflow,
    registrationAvailable: analysis.registrationAvailable,
    httpStatus: analysis.status,
    error: analysis.error,
    run: browser?.run,
    events: browser?.events,
  };
}

export function deleteSharedHistory(base, id) {
  return historyRequest(`${base}/${id}`, { method: 'DELETE' });
}

export async function loadRegistrationRequests(base, id, signal) {
  if (id) {
    const record = await historyRequest(`${base}/${id}`, { signal });
    return { ...record, photoUrl: `${base}/${record.id}/photo` };
  }
  const records = await historyRequest(base, { signal });
  return records.map((record) => ({ ...record, photoUrl: `${base}/${record.id}/photo` }));
}

export function saveRegistrationRequest(base, id) {
  return historyRequest(`${base}/${id}`, { method: 'PUT' });
}

export function labelTitle(label) {
  return label?.koreanName?.trim() || label?.englishName?.trim() || '';
}
