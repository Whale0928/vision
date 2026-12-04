import React, { useEffect, useRef, useState } from 'react';
import RecordPhoto from './RecordPhoto.jsx';
import { labelTitle, loadRegistrationRequests } from './history.js';

const requestedDate = new Intl.DateTimeFormat('ko-KR', { dateStyle: 'medium', timeStyle: 'short' });

function RequestDate({ value }) {
  return <time dateTime={value}>{requestedDate.format(new Date(value))}</time>;
}

export default function RegistrationRequests({ base, selected, onSelect }) {
  const [data, setData] = useState(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const heading = useRef(null);

  useEffect(() => {
    const controller = new AbortController();
    setFailed(false);
    void loadRegistrationRequests(base, selected, controller.signal).then((records) => {
      if (!controller.signal.aborted) setData(records);
    }).catch(() => {
      if (!controller.signal.aborted) setFailed(true);
    });
    return () => controller.abort();
  }, [base, selected, attempt]);

  useEffect(() => { heading.current?.focus(); }, [data]);

  if (selected && data) {
    const name = labelTitle(data.label);
    return (
      <>
        <div className="history-detail-actions">
          <button type="button" className="history-back" onClick={() => onSelect(null)}><span aria-hidden="true">‹</span> 요청 목록</button>
        </div>
        <div className="record-overview">
          <RecordPhoto src={data.photoUrl} alt="등록을 요청한 술 사진" className="history-photo" />
          <header className="record-heading">
            <p className="record-status">등록 요청 접수</p>
            <h1 ref={heading} tabIndex={-1}>{name || '이름을 확인할 술'}</h1>
            <RequestDate value={data.requestedAt} />
            {data.label?.visibleText && <div className="record-read-text"><h2>라벨에서 읽은 글자</h2><p>{data.label.visibleText}</p></div>}
          </header>
        </div>
      </>
    );
  }

  return (
    <>
      {selected && <button type="button" className="history-back" onClick={() => onSelect(null)}><span aria-hidden="true">‹</span> 요청 목록</button>}
      <header className="intro"><h1 ref={heading} tabIndex={-1}>{selected ? '등록 요청 상세' : '등록 요청'}</h1></header>
      {failed && <>
        <p className="history-empty" role="status">등록 요청을 불러오지 못했어요.</p>
        <button className="text-action" type="button" onClick={() => setAttempt((count) => count + 1)}>다시 불러오기</button>
      </>}
      {!data && !failed && <p className="history-empty" role="status">등록 요청을 불러오고 있어요.</p>}
      {data?.length === 0 && <p className="history-empty">아직 등록 요청이 없어요. 사진으로 찾지 못한 술의 등록을 요청하면 여기에 모입니다.</p>}
      {!!data?.length && (
        <ol className="history-list">
          {data.map((record) => (
            <li key={record.id}>
              <button type="button" className="history-row" onClick={() => onSelect(record.id)}>
                <RecordPhoto src={record.photoUrl} alt="" className="history-thumb" />
                <span className="history-row-copy">
                  <strong>{labelTitle(record.label) || '이름을 확인할 술'}</strong>
                  <span><RequestDate value={record.requestedAt} /></span>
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
