# Vision 데모

저장소 루트에서 다음 명령으로 데모를 실행하고 `http://127.0.0.1:8080/vision`을 연다. Java 21, `python/`의 가상환경, 루트 `.env`의 `GPT_API_KEY` 또는 `OPENAI_API_KEY`가 필요하다.

```bash
./springboot/gradlew -p springboot test bootJar
python/.venv/bin/python springboot/run-dev.py
```

`run-dev.py`는 루트 `.env` 또는 실행 환경에서 설정을 읽는다. 제품을 검색하려면 `VISION_CATALOG_JDBC_URL`, `VISION_CATALOG_USERNAME`, `VISION_CATALOG_PASSWORD`에 개발용 읽기 전용 카탈로그 연결 정보를 설정한다. 이 파일은 로컬에 보관한다.

Docker Compose로 띄우려면 저장소 루트에서 다음 명령을 실행한다.

```bash
python/.venv/bin/python springboot/run-dev.py --docker up -d --build
python/.venv/bin/python springboot/run-dev.py --docker logs -f vision
```

컨테이너는 호스트의 `127.0.0.1:8084`에 연결하고, `springboot/.data/docker/`에 공유 SQLite와 서버 로그를 저장한다. 개발 DB와 OpenAI 설정은 실행할 때 넘긴다. 기존 Quick Tunnel을 연결할 때는 터널 프로세스를 유지하고, 로컬 비공개 설정인 `springboot/.data/docker-preview.env`에 기존 `SERVER_SERVLET_CONTEXT_PATH`와 `VISION_DIAGNOSTICS_VIEW_TOKEN`을 지정한다.

사진을 찍거나 앨범에서 선택하면 브라우저가 `POST /vision/analyze`로 JPEG를 보낸다. Spring AI `ChatClient`가 OpenAI Responses API로 사진을 판독한다. `springboot/src/main/resources/prompts/bottle-label.txt`가 판독 기준을 정의한다. 개발 DB에서 제품이 좁혀지면 보틀노트 링크를 표시한다. 두 제품 이상이 비슷하게 맞으면 후보를 보여준다.

비저닝 탭은 사진 아래에 처리 상태와 경과 시간을 표시한다. 같은 데모에 접속한 사람은 히스토리 탭에서 서버가 받은 분석을 함께 본다. 상세 화면은 분석에 사용한 JPEG, 요청 프롬프트, 모델 응답, 실행 데이터를 보여준다. 기록을 삭제하면 분석 내용과 사진이 모든 접속자의 히스토리에서 사라진다.

공유 히스토리는 Spring Boot 실행 디렉터리의 `.data/vision-history.sqlite`에 저장한다. 환경 변수 `VISION_HISTORY_DATABASE`로 파일 경로를 지정할 수 있다. 데모 주소에 접속할 수 있는 사람은 공유 기록을 조회하고 삭제할 수 있다.

서버는 SQLite 메모리 DB에 사진 선택, Vision 판독, 개발 DB 조회와 매칭 결과를 저장한다. 한국어 로그에서 같은 실행 번호로 각 단계를 찾는다. 로그에는 사진, 파일명, 라벨 원문을 남기지 않는다. 로그 파일도 남기려면 Spring Boot 실행 시 `--logging.file.name=.data/vision.log`를 붙인다.

`GET /vision/runs`는 최근 실행 50건을, `GET /vision/runs/diagnostics`는 최근 진단 150건을 반환한다. `runId`로 한 실행의 진단을 조회할 수 있다. 공개 주소를 열 때 `VISION_DIAGNOSTICS_VIEW_TOKEN`을 설정하면 진단 조회에는 `X-Vision-Debug-Key` 헤더가 필요하다. SQLite는 서버를 재시작할 때 초기화된다.

`npm ci`와 `npm run dev`로 Vite 화면을 확인할 수 있다. 사진 분석과 제품 조회는 Spring Boot가 제공한다.

## 라이선스

빌드의 `dependency-licenses.md`에 프런트엔드 번들 고지를 포함한다.

`public/sample.jpg`는 Wikimedia Commons의 Blueye 사진 원본이다. 사진에는 CC BY-SA 3.0을 적용한다. [사진 원본](https://commons.wikimedia.org/wiki/File:Bottle_of_Glenfiddich_12yo.jpg) · [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/)
