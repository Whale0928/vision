import React, { useEffect, useRef, useState } from 'react';
import RecordPhoto from './RecordPhoto.jsx';
import { labelTitle, loadSharedDetail } from './history.js';

const historyDate = new Intl.DateTimeFormat('ko-KR', { dateStyle: 'medium', timeStyle: 'short' });
const sourceName = { CAMERA: '카메라', GALLERY: '앨범', SAMPLE: '샘플' };
const outcomeName = { MATCH: '찾은 제품', CANDIDATES: '제품 후보', NO_MATCH: '일치 없음', FAILED: '분석 실패' };
const browserSteps = { START: '사진 분석 요청', IMAGE_READY: '전송할 사진 준비', ERROR: '분석 오류' };
const decisionLabels = {
  READY: '제품 검색에 쓸 글자가 보여요.',
  NO_BOTTLE: '주류 병이 보이지 않아요.',
  UNREADABLE_LABEL: '라벨 글자를 읽기 어려워요.',
  UNCERTAIN: '사진만으로 판단하기 어려워요.',
};

function timeSpent(ms) {
  return typeof ms === 'number' ? (ms / 1000).toFixed(2) + '초' : '';
}

function RawData({ title, value }) {
  if (value == null || value === '') return null;
  return (
    <div className="record-raw-block">
      <h3>{title}</h3>
      <pre tabIndex={0}>{typeof value === 'string' ? value : JSON.stringify(value, null, 2)}</pre>
    </div>
  );
}

function Stage({ title, ms, children }) {
  return (
    <section className="record-stage">
      <header className="record-stage-heading"><h2>{title}</h2>{timeSpent(ms) && <span>{timeSpent(ms)}</span>}</header>
      {children}
    </section>
  );
}

function Fold({ title, children }) {
  return <details className="record-fold"><summary>{title}</summary><div className="record-fold-body">{children}</div></details>;
}

function ProductLinks({ products }) {
  return (
    <ul className="history-product-links">
      {products.map((product) => (
        <li key={product.productUrl}><a href={product.productUrl} target="_blank" rel="noreferrer">{product.product}<span aria-hidden="true">↗</span></a></li>
      ))}
    </ul>
  );
}

function Detail({ record, back, onDelete }) {
  const heading = useRef(null);
  const [deleting, setDeleting] = useState(false);
  useEffect(() => { heading.current?.focus(); }, [record.id]);
  const { request, response, search, decision } = record.workflow ?? {};
  const steps = record.workflow?.steps ?? [];
  const { output, parsedLabel: label, ...metadata } = response ?? {};
  const { prompt, ...requestMetadata } = request ?? {};
  const vision = steps.findLast((step) => step.kind === 'VISION')?.data;
  const catalog = steps.findLast((step) => step.kind === 'CATALOG')?.data;
  const name = labelTitle(label);
  const result = record.products ?? [];
  const labelOutcome = label?.bottle === false ? '사진에 주류 병이 보이지 않아요.'
    : label?.labelLegible === false ? '제품을 찾을 수 있는 라벨 글자를 읽지 못했어요.'
      : name || '라벨에서 읽은 제품 이름이 없어요.';
  const catalogOutcome = result.length ? '제품 '+ result.length + '개를 찾았어요.'
    : catalog?.outcome === 'FAILED' ? '보틀노트 제품을 조회하지 못했어요.'
      : catalog?.outcome === 'NO_MATCH' ? '읽은 라벨과 일치하는 제품이 없어요.'
        : '제품을 검색할 단서가 부족했어요.';
  let headingText = outcomeName[record.status] || '검색 결과';
  if (record.status === 'MATCH') headingText = result[0]?.product || headingText;
  if (record.status === 'CANDIDATES' && result.length) headingText = '제품 후보 ' + result.length + '개';
  if (record.registrationAvailable) headingText = '일치하는 제품 없음';
  else if (record.status === 'NO_MATCH' && label?.bottle === false) headingText = '주류 병이 보이지 않아요';
  else if (record.status === 'NO_MATCH' && label?.labelLegible === false) headingText = '라벨 글자를 읽기 어려워요';

  async function remove() {
    if (!window.confirm('공유 검색 히스토리에서 이 사진과 분석 기록을 삭제할까요?')) return;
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
      <div className="record-overview">
        <RecordPhoto src={record.photoUrl} alt="분석에 사용한 사진" className="history-photo" />
        <header className="record-heading">
          <p className="record-status">검색 상세</p>
          <h1 ref={heading} tabIndex={-1}>{headingText}</h1>
          {!result.length && name && <p className="record-identity">{name}</p>}
          <dl className="record-facts">
            <div><dt>촬영 출처</dt><dd>{sourceName[record.source] ?? record.source}</dd></div>
            <div><dt>검색 시각</dt><dd><time dateTime={record.date}>{historyDate.format(new Date(record.date))}</time></dd></div>
            {timeSpent(record.durationMs) && <div><dt>전체 시간</dt><dd>{timeSpent(record.durationMs)}</dd></div>}
          </dl>
          {result.length > 0 && <ProductLinks products={result} />}
          {record.error && <p className="error" role="note">{record.error}</p>}
        </header>
      </div>

      <div className="record-stages">
        {decision && <Stage title="사진 적합성" ms={decision.elapsedMs}>
          <p>{decisionLabels[decision.choice] ?? '사진 적합성을 확인하지 못했어요.'}</p>
          <p className="record-meta">Decisions{decision.model && ' / ' + decision.model} · 참고 판정</p>
          <Fold title="Decisions 요청과 응답"><RawData title="판정 데이터" value={decision} /></Fold>
        </Stage>}
        {(request || response || vision) && <Stage title="라벨 판독" ms={vision?.elapsedMs}>
          <p>{response ? labelOutcome : '라벨 판독 응답을 받지 못했어요.'}</p>
          {(response?.model || request?.model) && <p className="record-meta">{response?.model || request.model}</p>}
          {label?.englishName && label.englishName !== name && <p className="record-meta">{label.englishName}</p>}
          {label?.visibleText && <div className="record-read-text"><h3>라벨에서 읽은 글자</h3><p>{label.visibleText}</p></div>}
          <Fold title="판독 요청과 응답">
            <RawData title="요청 프롬프트" value={prompt} />
            {request && <RawData title="요청 설정" value={requestMetadata} />}
            <RawData title="응답 원문" value={output} />
            {response && <RawData title="응답 상세" value={{ ...metadata, parsedLabel: label }} />}
          </Fold>
        </Stage>}
        {(search || catalog || label?.labelLegible === false || label?.bottle === false) && <Stage title="제품 검색" ms={catalog?.dbMs}>
          <p>{catalogOutcome}</p>
          {!!search?.queryTerms?.length && <ul className="record-terms" aria-label="검색어">
            {search.queryTerms.map((term) => <li key={term}>{term}</li>)}
          </ul>}
          {(search || catalog) && <Fold title="제품 검색 데이터">
            <RawData title="검색 조건" value={search} />
            <RawData title="DB 조회 결과" value={catalog} />
          </Fold>}
        </Stage>}
        <Fold title="실행 로그">
          <ol className="history-steps">
            {record.events?.map((event, index) => (
              <li key={index}><span>{browserSteps[event.phase] ?? event.phase}</span><small>{event.elapsedMs} ms</small></li>
            ))}
            {steps.map((entry, index) => (
              <li key={'server-' + index}><span>{entry.message}</span></li>
            ))}
          </ol>
          <RawData title="실행 데이터" value={{ runId: record.id, summary: record.run, browser: record.events, server: steps, httpStatus: record.httpStatus, match: record.match }} />
        </Fold>
      </div>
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
                <RecordPhoto src={record.photoUrl} alt="" className="history-thumb" />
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
