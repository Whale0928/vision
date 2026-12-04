import React, { useEffect, useRef, useState } from 'react';
import { loadSharedDetail } from './history.js';

const historyDate = new Intl.DateTimeFormat('ko-KR', { dateStyle: 'medium', timeStyle: 'short' });
const sourceName = { CAMERA: '카메라', GALLERY: '앨범', SAMPLE: '샘플' };
const outcomeName = { MATCH: '제품 찾음', CANDIDATES: '제품 후보', NO_MATCH: '일치 없음', FAILED: '분석 실패' };
const browserSteps = { START: '사진 분석 요청', IMAGE_READY: '전송할 사진 준비', ERROR: '분석 오류' };

function PhotoPreview({ src, alt, className }) {
  const [failed, setFailed] = useState(false);

  return (
    <div className={className}>
      {!failed
        ? <img src={src} alt={alt} loading="lazy" onError={() => setFailed(true)} />
        : <span>미리보기 없음</span>}
    </div>
  );
}

function TextSection({ title, value, className = '' }) {
  if (value == null || value === '') return null;
  return (
    <section className={'history-section ' + className}>
      <h2>{title}</h2>
      <pre tabIndex={0}>{typeof value === 'string' ? value : JSON.stringify(value, null, 2)}</pre>
    </section>
  );
}

function Detail({ record, back, onDelete }) {
  const heading = useRef(null);
  const [deleting, setDeleting] = useState(false);
  useEffect(() => { heading.current?.focus(); }, [record.id]);
  const { request, response, search, steps } = record.workflow ?? {};
  const { output, ...metadata } = response ?? {};
  const { prompt, ...requestMetadata } = request ?? {};

  async function remove() {
    if (!window.confirm('같은 데모에 접속한 모든 사람의 히스토리에서 이 사진과 분석 기록을 삭제할까요?')) return;
    setDeleting(true);
    try {
      await onDelete(record);
    } finally {
      setDeleting(false);
    }
  }

  return (
    <>
      <div className="history-detail-actions">
        <button type="button" className="history-back" onClick={back}><span aria-hidden="true">‹</span> 목록으로</button>
        <button type="button" className="history-delete" disabled={deleting} onClick={remove}>기록 삭제</button>
      </div>
      <header className="intro history-detail-heading">
        <h1 ref={heading} tabIndex={-1}>분석 상세</h1>
        <time dateTime={record.date}>{historyDate.format(new Date(record.date))}</time>
      </header>

      <section className="history-section">
        <h2>분석에 사용한 사진</h2>
        <PhotoPreview src={record.photoUrl} alt="분석에 사용한 사진" className="history-photo" />
      </section>

      {!!record.products.length && (
        <details className="history-section history-fold">
          <summary>제품 결과 {record.products.length}개</summary>
          <ul className="history-product-links">
            {record.products.map((product) => (
              <li key={product.productUrl}><a href={product.productUrl} target="_blank" rel="noreferrer">{product.product}<span aria-hidden="true">↗</span></a></li>
            ))}
          </ul>
        </details>
      )}

      <section className="history-section">
        <h2>처리 로그</h2>
        <p className="history-run-meta">{sourceName[record.source]} · {outcomeName[record.status]} · {(record.durationMs / 1000).toFixed(2)} sec</p>
        <ol className="history-steps">
          {record.events?.map((event, index) => (
            <li key={index}><span>{browserSteps[event.phase] ?? event.phase}</span><small>{event.elapsedMs} ms</small></li>
          ))}
          {steps?.map((entry, index) => (
            <li key={'server-' + index}><span>{entry.message}</span></li>
          ))}
        </ol>
        {record.error && <p className="error" role="note">{record.error}</p>}
      </section>
      <TextSection title="요청 프롬프트" value={prompt} />
      <TextSection title="OpenAI 응답 원문" value={output} />
      {response && <TextSection title="응답 상세" value={metadata} />}
      {request && <TextSection title="요청 설정" value={requestMetadata} />}
      <TextSection title="제품 조회 데이터" value={search} />
      <TextSection title="실행 데이터" value={{ runId: record.id, summary: record.run, browser: record.events, server: steps, httpStatus: record.httpStatus, match: record.match }} />
    </>
  );
}

function SharedDetail({ base, id, back, onDelete }) {
  const [detail, setDetail] = useState(null);
  const [error, setError] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    setError(false);
    void loadSharedDetail(base, id, controller.signal).then((value) => {
      if (!controller.signal.aborted) setDetail(value);
    }).catch(() => {
      if (!controller.signal.aborted) setError(true);
    });
    return () => controller.abort();
  }, [base, id, attempt]);

  if (detail) return <Detail record={detail} back={back} onDelete={onDelete} />;
  return (
    <>
      <button type="button" className="history-back" onClick={back}><span aria-hidden="true">‹</span> 목록으로</button>
      <p className="history-empty" role="status">{error ? '분석 상세를 불러오지 못했어요.' : '분석 상세를 불러오고 있어요.'}</p>
      {error && <button type="button" className="text-action" onClick={() => setAttempt((count) => count + 1)}>다시 불러오기</button>}
    </>
  );
}

export default function History({ records, selected, onSelect, onDelete, sharedBase, loadState }) {
  const current = records.find((record) => record.id === selected);
  const listHeading = useRef(null);
  useEffect(() => {
    if (selected === null) listHeading.current?.focus();
  }, [selected]);

  if (current) {
    return <SharedDetail key={current.id} base={sharedBase} id={current.id} back={() => onSelect(null)} onDelete={onDelete} />;
  }

  return (
    <>
      <header className="intro"><h1 ref={listHeading} tabIndex={-1}>히스토리</h1></header>
      {loadState === 'loading' && <p className="history-empty" role="status">공유 기록을 불러오고 있어요.</p>}
      {loadState === 'error' && <p className="history-empty" role="status">공유 기록을 불러오지 못했어요. 잠시 후 다시 확인해 주세요.</p>}
      {records.length === 0 && loadState === 'ready' && (
        <p className="history-empty">아직 분석 기록이 없어요. 비저닝에서 병을 찍으면 기록이 여기에 쌓여요.</p>
      )}
      {records.length > 0 && (
        <ol className="history-list">
          {records.map((record) => (
            <li key={record.id}>
              <button type="button" className="history-row" onClick={() => onSelect(record.id)}>
                <PhotoPreview src={record.photoUrl} alt="" className="history-thumb" />
                <span className="history-row-copy">
                  <strong>{record.products[0]?.product ?? outcomeName[record.status] ?? '사진 분석'}</strong>
                  <span>
                    <time dateTime={record.date}>{historyDate.format(new Date(record.date))}</time>
                    {record.products.length > 1 && ' · 후보 ' + record.products.length + '개'}
                  </span>
                </span>
                <span className="history-row-arrow" aria-hidden="true">›</span>
              </button>
            </li>
          ))}
        </ol>
      )}
    </>
  );
}
