import React, { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import History from './History.jsx';
import RegistrationRequests from './RegistrationRequests.jsx';
import { deleteSharedHistory, labelTitle, loadSharedHistory, saveRegistrationRequest } from './history.js';
import { startRun } from './workflow.js';
import './style.css';

const root = document.getElementById('root');
const assetBase = root.dataset.assetBase ?? import.meta.env.BASE_URL;
const samplePhoto = assetBase + 'sample.jpg';
const sharedHistoryBase = root.dataset.history;
const registrationBase = root.dataset.registration;

async function postLog(path, record) {
  if (!root.dataset.runLog) return;
  const response = await fetch(root.dataset.runLog + path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(record),
    keepalive: true,
  });
  if (!response.ok) throw new Error('Run log request failed.');
}

async function jpeg(url) {
  const image = new Image();
  image.src = url;
  await image.decode();
  const scale = Math.min(1, 1800 / Math.max(image.naturalWidth, image.naturalHeight));
  const canvas = document.createElement('canvas');
  canvas.width = Math.max(1, Math.round(image.naturalWidth * scale));
  canvas.height = Math.max(1, Math.round(image.naturalHeight * scale));
  canvas.getContext('2d').drawImage(image, 0, 0, canvas.width, canvas.height);
  const blob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/jpeg', 0.9));
  if (!blob) throw new Error('Image conversion failed.');
  return { blob, width: canvas.width, height: canvas.height };
}

async function previewHeif(file) {
  const body = new FormData();
  body.append('photo', file, 'label.heic');
  const response = await fetch(root.dataset.photoPreview, { method: 'POST', body });
  if (!response.ok) throw Object.assign(new Error('Photo preview failed.'), { httpStatus: response.status });
  return response.blob();
}

async function analyze(runId, photo, source) {
  const body = new FormData();
  body.append('runId', runId);
  body.append('photo', photo, 'label.jpg');
  body.append('source', source);
  const response = await fetch(root.dataset.analyze, { method: 'POST', body });
  const data = await response.json().catch(() => null);
  return { ok: response.ok, httpStatus: response.status, data, historySaved: response.headers.get('X-Vision-History-Saved') === 'true' };
}

async function readProgress(runId, signal) {
  if (!root.dataset.progress) return [];
  const url = new URL(root.dataset.progress, location.href);
  url.searchParams.set('runId', runId);
  const response = await fetch(url, { signal });
  return response.ok ? response.json() : [];
}

const stageLabels = {
  CHECKING_PHOTO: 'Decisions가 사진 적합성을 확인하고 있어요.',
  PHOTO_CHECKED: '사진 적합성을 확인했어요.',
  PHOTO_CHECK_FAILED: '사진 적합성 확인을 마치지 못했어요. Vision 판독을 계속해요.',
  READING: 'Vision이 라벨을 읽고 있어요.',
  READ: '라벨 글자를 읽었어요.',
  UNREADABLE: '라벨에서 제품 이름을 읽지 못했어요.',
  ANALYSIS_FAILED: '라벨 판독이 중단됐어요.',
  SEARCHING: '보틀노트에서 제품을 찾고 있어요.',
  SEARCHED: '보틀노트에서 제품 조회를 마쳤어요.',
  SEARCH_FAILED: '보틀노트 제품 조회가 중단됐어요.',
};

function ProcessingLog({ activity }) {
  const [clock, setClock] = useState(() => performance.now());
  const { started, finished, sent, stages, outcome } = activity;
  const active = finished === null;

  useEffect(() => {
    if (!active) return;
    const interval = setInterval(() => setClock(performance.now()), 50);
    return () => clearInterval(interval);
  }, [started, active]);

  const elapsed = (Math.max(0, (finished ?? clock) - started) / 1000).toFixed(2).padStart(5, '0');
  const steps = ['사진을 준비하고 있어요.'];
  if (sent) steps.push('사진을 서버로 보내고 있어요.');
  steps.push(...stages.map((stage) => stageLabels[stage]).filter(Boolean));
  const label = active ? '분석 중' : {
    MATCH: '분석 완료', NO_MATCH: '일치하는 제품 없음', RETAKE: '다시 촬영 필요', FAILED: '분석 실패',
  }[outcome];

  return (
    <details className="processing-log" open={active}>
      <summary className="processing-summary">
        <span><span className="processing-caption">처리 상태</span><strong role="status">{label}</strong></span>
        <span className="processing-time" aria-label={'경과 시간 ' + elapsed + '초'}>{elapsed} <small>sec</small></span>
      </summary>
      <ol className="processing-steps" aria-live={active ? 'polite' : 'off'}>
        {steps.map((step, index) => (
          <li key={step} className={active && index === steps.length - 1 ? 'current-step' : ''}>{step}</li>
        ))}
      </ol>
    </details>
  );
}

function Result({ match: result, registrationId, requested, saving, notice, onRequest, onViewRequest }) {
  if (!result.automatic) {
    return (
      <section className="result candidates" aria-labelledby="product-title">
        <h2 id="product-title">이 술이 맞을까요?</h2>
        <p className="sample-result">병 라벨과 같은 제품을 선택하세요.</p>
        <ul>
          {result.products.map((product) => (
            <li key={product.productUrl}>
              <a href={product.productUrl} target="_blank" rel="noreferrer">{product.product}<span aria-hidden="true">↗</span></a>
            </li>
          ))}
          {registrationId && <li>
            <button className="text-action candidate-registration" type="button" disabled={saving}
              onClick={() => requested ? onViewRequest(registrationId) : void onRequest(registrationId)}>
              {requested ? '요청 기록 보기' : saving ? '등록 요청을 저장하고 있어요' : '아니에요, 추가 요청할게요'}
            </button>
          </li>}
        </ul>
      </section>
    );
  }

  const product = result.products[0];
  const { host, pathname } = new URL(product.productUrl);

  async function copyLink() {
    try {
      await navigator.clipboard.writeText(product.productUrl);
      notice('제품 링크를 복사했어요.');
    } catch {
      notice('링크를 복사하지 못했어요. 제품 페이지에서 주소를 복사해 주세요.');
    }
  }

  return (
    <section className="result" aria-labelledby="product-title">
      <div className="product-heading">
        <p className="sample-result">이 술을 찾았어요</p>
        <h2 id="product-title">{product.product}</h2>
        <p className="link-address">{host}{pathname}</p>
      </div>
      <a className="primary" href={product.productUrl} target="_blank" rel="noreferrer">보틀노트에서 보기<span aria-hidden="true">↗</span></a>
      <button className="text-action copy" type="button" onClick={copyLink}>링크 복사</button>
    </section>
  );
}

function NextStep({ state, saving, onRequest, onViewRequest }) {
  if (!state) return null;
  if (state.kind === 'retake') {
    return <section className="next-step" aria-labelledby="next-step-title">
      <h2 id="next-step-title">다시 찍어 주세요</h2>
      <p>{state.guidance}</p>
    </section>;
  }
  return (
    <section className="next-step" aria-labelledby="next-step-title">
      <h2 id="next-step-title">{state.requestId ? '등록 요청을 남겼어요' : state.id ? '이 술의 등록을 요청할까요?' : '일치하는 제품이 없어요'}</h2>
      {state.name && <p className="next-step-label">{state.name}</p>}
      {state.requestId
        ? <button type="button" className="secondary" onClick={() => onViewRequest(state.requestId)}>요청 기록 보기</button>
        : state.id && <button type="button" className="primary" disabled={saving} onClick={() => void onRequest(state.id)}>
          {saving ? '등록 요청을 저장하고 있어요' : '등록 요청'}
        </button>}
    </section>
  );
}

function App() {
  const camera = useRef(null);
  const gallery = useRef(null);
  const running = useRef(false);
  const lastNotice = useRef(0);
  const [view, setView] = useState('vision');
  const [sharedHistory, setSharedHistory] = useState([]);
  const [historyLoad, setHistoryLoad] = useState(sharedHistoryBase ? 'loading' : 'ready');
  const [historyRevision, refreshHistory] = useState(0);
  const [selectedHistory, setSelectedHistory] = useState(null);
  const [selectedRegistration, setSelectedRegistration] = useState(null);
  const [nextStep, setNextStep] = useState(null);
  const [savingRegistration, setSavingRegistration] = useState(false);
  const [photo, setPhoto] = useState(null);
  const [failedPreview, setFailedPreview] = useState(null);
  const [activity, setActivity] = useState(null);
  const [error, setError] = useState('');
  const [result, setResult] = useState(null);
  const [notices, setNotices] = useState([]);
  const busy = activity?.finished === null;
  const activeRun = busy ? activity.id : null;

  useEffect(() => () => {
    if (photo?.startsWith('blob:')) URL.revokeObjectURL(photo);
  }, [photo]);

  useEffect(() => {
    if (!sharedHistoryBase || view !== 'history') return;
    const controller = new AbortController();
    let timer;
    async function load() {
      try {
        const records = await loadSharedHistory(sharedHistoryBase, controller.signal);
        if (!controller.signal.aborted) {
          setSharedHistory(records);
          setHistoryLoad('ready');
        }
      } catch {
        if (!controller.signal.aborted) setHistoryLoad('error');
      } finally {
        if (!controller.signal.aborted) timer = setTimeout(load, 5000);
      }
    }
    void load();
    return () => {
      controller.abort();
      clearTimeout(timer);
    };
  }, [view, historyRevision]);

  function updateStages(id, stages) {
    setActivity((current) => current?.id === id && stages.length > current.stages.length
      ? { ...current, stages } : current);
  }

  useEffect(() => {
    if (!activeRun) return;
    const controller = new AbortController();
    let timer;
    async function poll() {
      try {
        const stages = await readProgress(activeRun, controller.signal);
        if (!controller.signal.aborted) updateStages(activeRun, stages);
      } catch {
        // Progress is optional while the analysis request is running.
      } finally {
        if (!controller.signal.aborted) timer = setTimeout(poll, 350);
      }
    }
    void poll();
    return () => {
      controller.abort();
      clearTimeout(timer);
    };
  }, [activeRun]);

  function addNotice(text) {
    const id = ++lastNotice.current;
    setNotices((items) => [...items, { id, text }]);
  }

  function openRegistration(id) {
    setSelectedRegistration(id);
    setView('registration');
  }

  async function submitRegistration(id) {
    setSavingRegistration(true);
    try {
      const record = await saveRegistrationRequest(registrationBase, id);
      setNextStep((step) => step?.id === id ? { ...step, requestId: record.id } : step);
      setResult((current) => current?.registrationId === id ? { ...current, requested: true } : current);
      openRegistration(record.id);
      addNotice('등록 요청을 저장했어요.');
    } catch {
      addNotice('등록 요청을 저장하지 못했어요. 다시 시도해 주세요.');
    } finally {
      setSavingRegistration(false);
    }
  }

  async function removeHistory(record) {
    try {
      await deleteSharedHistory(sharedHistoryBase, record.id);
      setSharedHistory((previous) => previous.filter((entry) => entry.id !== record.id));
      refreshHistory((version) => version + 1);
      setSelectedHistory((current) => current === record.id ? null : current);
      if (!running.current && activity?.id === record.id) {
        setPhoto(null);
        setResult(null);
        setActivity(null);
        setError('');
        setNextStep(null);
      }
      addNotice('분석 기록을 삭제했어요.');
    } catch {
      addNotice('분석 기록을 삭제하지 못했어요. 다시 시도해 주세요.');
    }
  }

  async function analyzePhoto(url, source, heif) {
    if (running.current) {
      if (url?.startsWith('blob:')) URL.revokeObjectURL(url);
      return;
    }
    if (!root.dataset.analyze) {
      if (url?.startsWith('blob:')) URL.revokeObjectURL(url);
      setError('사진 분석은 Spring Boot 데모에서 사용할 수 있어요.');
      return;
    }
    running.current = true;
    const run = startRun(source);
    const started = performance.now();
    let step = 'INPUT';
    let outcome = 'FAILED';
    let analyzed;
    let pending = Promise.resolve();
    function event(phase, details) {
      const data = run.event(phase, details);
      pending = pending.then(() => postLog('/events', data)).catch(() => {});
    }
    function log(branch, outcome) {
      const summary = run.finish(branch, outcome);
      void pending.then(() => postLog('', summary)).catch(() => addNotice('실행 기록을 저장하지 못했어요.'));
    }

    setPhoto(url);
    setFailedPreview(null);
    setResult(null);
    setNextStep(null);
    setError('');
    setActivity({ id: run.id, started, finished: null, sent: false, stages: [], outcome: null });
    event('START');
    try {
      let upload;
      if (heif) {
        upload = await previewHeif(heif);
        setPhoto(URL.createObjectURL(upload));
      } else {
        const { blob, width, height } = await jpeg(url);
        event('IMAGE_READY', { width, height });
        upload = blob;
      }
      run.step(step);
      step = 'VISION';
      setActivity((current) => ({ ...current, sent: true }));
      analyzed = await analyze(run.id, upload, source);
      const match = analyzed.data?.match;
      if (!analyzed.ok || !match) throw Object.assign(new Error('Vision analysis failed.'), { httpStatus: analyzed.httpStatus });
      run.step(step);
      if (!match.products.length) {
        outcome = analyzed.data.registrationAvailable ? 'NO_MATCH' : 'RETAKE';
        log('NO_MATCH');
        const label = analyzed.data.workflow?.response?.parsedLabel;
        if (analyzed.data.registrationAvailable) {
          setNextStep({ kind: 'missing', name: labelTitle(label), id: analyzed.historySaved && registrationBase ? run.id : null });
        } else {
          setNextStep({ kind: 'retake', guidance: label?.bottle === false
            ? '술병 전체가 화면 안에 들어오게 찍어 주세요.'
            : '병 앞면의 라벨이 선명하게 보이도록 가까이서 찍어 주세요.' });
        }
        return;
      }
      run.step('RESULT');
      outcome = 'MATCH';
      log(match.automatic ? 'MATCH' : 'CANDIDATES');
      setResult({ match, registrationId: analyzed.data.registrationAvailable && analyzed.historySaved && registrationBase ? run.id : null });
    } catch (failure) {
      run.step(step, 'FAILED');
      event('ERROR', { failure: step + '_FAILED', httpStatus: failure.httpStatus });
      log(null, 'FAILED');
      if (heif && failure.httpStatus === 413) {
        setError('사진이 너무 커요. 4 MB 이하 사진을 선택해 주세요.');
      } else if (heif && step === 'INPUT' && failure.httpStatus === 429) {
        setError('다른 사진을 변환하고 있어요. 잠시 후 다시 시도해 주세요.');
      } else if (step === 'INPUT') {
        setPhoto(null);
        setError('사진을 열지 못했어요. 다른 사진을 선택해 주세요.');
      } else {
        setError(analyzed?.data?.error ?? '제품 분석을 완료하지 못했어요. 잠시 기다렸다 다시 시도해 주세요.');
      }
    } finally {
      running.current = false;
      const finished = performance.now();
      setActivity((current) => current?.id === run.id ? { ...current, finished, outcome } : current);
      if (analyzed?.historySaved) {
        refreshHistory((version) => version + 1);
      } else if (analyzed?.data?.workflow) {
        addNotice('공유 기록을 저장하지 못했어요.');
      }
      if (step === 'VISION') void readProgress(run.id).then((stages) => updateStages(run.id, stages)).catch(() => {});
    }
  }

  function selectPhoto(event, source) {
    const file = event.currentTarget.files[0];
    event.currentTarget.value = '';
    if (!file) return;
    const heif = /^image\/hei[cf](?:-sequence)?$/i.test(file.type) || /\.hei[cf]$/i.test(file.name);
    void analyzePhoto(URL.createObjectURL(file), source, heif ? file : null);
  }

  return (
    <>
      <header className="topbar"><span className="wordmark">Vision</span><span className="demo-label">사진 검색 데모</span></header>
      <nav className="view-nav" data-registration={Boolean(registrationBase)} aria-label="사진 검색 메뉴">
        <button type="button" aria-pressed={view === 'vision'} onClick={() => setView('vision')}>비저닝</button>
        <button type="button" aria-pressed={view === 'history'} onClick={() => {
          setSelectedHistory(null);
          setView('history');
        }}>히스토리</button>
        {registrationBase && <button type="button" aria-pressed={view === 'registration'} onClick={() => openRegistration(null)}>등록 요청</button>}
      </nav>
      <main hidden={view !== 'vision'}>
        <header className="intro">
          <h1>사진으로 제품 찾기</h1>
          <p>병 앞면을 찍거나 앨범에서 사진을 선택하세요.</p>
        </header>

        <figure className="photo" data-preview={Boolean(photo)}>
          <img key={photo ?? samplePhoto} src={photo ?? samplePhoto} alt={photo ? '선택한 사진 미리보기' : '위스키 병의 정면 라벨 촬영 예시'}
            hidden={Boolean(photo && failedPreview === photo)} onError={() => setFailedPreview(photo)} />
          {photo && failedPreview === photo && <figcaption>{busy ? '미리보기를 준비하고 있어요' : '미리보기를 표시할 수 없어요'}</figcaption>}
          {!photo && <><span className="frame" aria-hidden="true" /><figcaption>촬영 예시</figcaption></>}
        </figure>

        {activity && <ProcessingLog activity={activity} />}
        {error && <p className="error" role="alert">{error}</p>}
        <div aria-live="polite">
          {result && <Result {...result} saving={savingRegistration} notice={addNotice} onRequest={submitRegistration} onViewRequest={openRegistration} />}
          <NextStep state={nextStep} saving={savingRegistration} onRequest={submitRegistration} onViewRequest={openRegistration} />
        </div>

        <div className="photo-actions">
          <input ref={camera} type="file" accept="image/*" capture="environment" aria-label="촬영 사진" onChange={(event) => selectPhoto(event, 'CAMERA')} hidden />
          <input ref={gallery} type="file" accept="image/*,.heic,.heif" aria-label="앨범 사진" onChange={(event) => selectPhoto(event, 'GALLERY')} hidden />
          <button className={photo && nextStep?.kind !== 'retake' ? 'secondary' : 'primary'} type="button" disabled={busy || savingRegistration} onClick={() => camera.current.click()}>
            <span className="camera-icon" aria-hidden="true" />{photo ? '다시 찍기' : '사진 찍기'}
          </button>
          <div className="photo-alternatives">
            <button className="text-action" type="button" disabled={busy || savingRegistration} onClick={() => gallery.current.click()}>앨범에서 선택</button>
            {!photo && <button className="text-action" type="button" disabled={busy || savingRegistration} onClick={() => analyzePhoto(samplePhoto, 'SAMPLE')}>샘플로 체험</button>}
          </div>
        </div>
        <p className="demo-note">선택한 사진을 OpenAI로 보내 라벨을 읽습니다.{sharedHistoryBase && ' 분석에 사용한 사진과 결과는 같은 데모에 접속한 사람과 공유됩니다.'}</p>

        <footer className="credits">
          샘플 사진 <a href="https://commons.wikimedia.org/wiki/File:Bottle_of_Glenfiddich_12yo.jpg">Blueye</a> (<a href="https://creativecommons.org/licenses/by-sa/3.0/">CC BY-SA 3.0</a>)
          {import.meta.env.PROD && <> · <a href={assetBase + 'dependency-licenses.md'}>라이선스</a></>}
        </footer>
      </main>
      <main hidden={view !== 'history'}>
        <History records={sharedHistory} selected={selectedHistory} onSelect={setSelectedHistory}
          onDelete={removeHistory} sharedBase={sharedHistoryBase} loadState={historyLoad} />
      </main>
      {view === 'registration' && <main>
        <RegistrationRequests key={selectedRegistration ?? 'list'} base={registrationBase}
          selected={selectedRegistration} onSelect={setSelectedRegistration} />
      </main>}
      <div className="notices" aria-live="polite">
        {notices.map(({ id, text }) => <div className="notice" key={id}><p>{text}</p><button type="button" onClick={() => setNotices((items) => items.filter((item) => item.id !== id))} aria-label="알림 닫기">×</button></div>)}
      </div>
    </>
  );
}

createRoot(root).render(<App />);
