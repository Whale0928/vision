import React, { useState } from 'react';

export default function RecordPhoto({ src, alt, className }) {
  const [failed, setFailed] = useState(false);

  return (
    <span className={className}>
      {!failed
        ? <img src={src} alt={alt} loading="lazy" onError={() => setFailed(true)} />
        : <span>미리보기 없음</span>}
    </span>
  );
}
