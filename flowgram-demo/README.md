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

컨테이너는 호스트의 `127.0.0.1:8084`에 연결한다. OpenAI 키가 설정되어 있으면 Docker 데모에서 Decisions를 켠다. 공유 SQLite와 서버 로그는 기본적으로 `springboot/.data/docker/`에 저장하므로 컨테이너를 재배포해도 기록이 남는다. 비어 있는 기록으로 실행하려면 `VISION_DOCKER_DATA_DIR`에 새 디렉터리를 지정한다. 기존 Quick Tunnel을 연결할 때는 터널 프로세스를 유지하고, 로컬 비공개 설정인 `springboot/.data/docker-preview.env`에 기존 `SERVER_SERVLET_CONTEXT_PATH`와 `VISION_DIAGNOSTICS_VIEW_TOKEN`을 지정한다. `VISION_DOCKER_DATA_DIR`도 같은 파일에서 설정할 수 있다.

## Decisions 연동 검증

기존 Docker 데모와 별도로 Decisions를 확인할 때는 빌드한 JAR를 복사해 8086 포트에서 실행한다. 사진과 로그는 `springboot/.data/decisions-dev/`에 저장한다.

```bash
./springboot/gradlew -p springboot bootJar
mkdir -p springboot/.data/decisions-dev
vision_build_dir=$(mktemp -d "$(pwd)/springboot/.data/decisions-dev/build.XXXXXX")
cp springboot/build/libs/vision-0.0.1.jar "$vision_build_dir/vision.jar"
VISION_DEV_JAR="$vision_build_dir/vision.jar" VISION_DECISION_PROVIDER=openai \
  python/.venv/bin/python springboot/run-dev.py --server.port=8086 \
  --vision.history.database=.data/decisions-dev/vision-history.sqlite \
  --logging.file.name=.data/decisions-dev/vision.log
```

`http://127.0.0.1:8086/vision`에서 사진을 분석한다. Spring AI Decisions가 `gpt-6-luna`로 사진 적합성을 먼저 확인하고, Vision 판독과 제품 조회가 이어진다. 히스토리에서 두 결과와 소요 시간을 비교한다. Decisions 요청이 실패해도 Vision 판독을 계속한다.

## 분석과 히스토리

사진을 찍거나 앨범에서 선택하면 브라우저가 `POST /vision/analyze`로 사진을 보낸다. 서버는 JAR에 포함된 [heic-decoder](https://github.com/Valuya/openize-heic-java)로 HEIC 및 HEVC 방식의 HEIF 사진을 읽고, 회전 방향을 적용해 긴 변이 최대 1,800 px인 JPEG로 변환한다. 브라우저는 다른 사진을 JPEG로 변환한 뒤 보낸다. 업로드 한도는 사진 한 장에 4 MB다.

Spring AI `ChatClient`가 OpenAI Responses API로 JPEG를 판독한다. 기본 모델은 `gpt-6-luna`이며 추론 수준은 `low`다. `VISION_OPENAI_MODEL`과 `VISION_OPENAI_REASONING_EFFORT`로 바꿀 수 있다. `springboot/src/main/resources/prompts/bottle-label.txt`가 판독 기준을 정의한다. 개발 DB에서 제품이 좁혀지면 보틀노트 링크를 표시한다. 두 제품 이상이 비슷하게 맞으면 후보를 보여준다.

비저닝 탭은 사진 아래에 처리 상태와 경과 시간을 표시한다. 사진이 흐리거나 주류 병이 보이지 않으면 다시 찍는 방법을 안내한다. 라벨을 읽고 검색했지만 일치하는 제품이 없을 때는 등록을 요청할 수 있다.

같은 데모의 히스토리 탭에서 검색한 사진과 제품 결과를 볼 수 있다. 상세 화면은 사진 적합성, 라벨 판독, 제품 검색을 순서대로 보여준다. 요청과 응답 원문은 각 단계에서 펼쳐 볼 수 있다. 등록 요청 탭에는 요청한 이름과 사진을 저장한다. 같은 검색에서 등록 요청을 다시 보내면 저장된 요청을 반환한다. 검색 기록을 삭제한 뒤에도 등록 요청의 이름과 사진은 남는다.

공유 히스토리는 Spring Boot 실행 디렉터리의 `.data/vision-history.sqlite`에 저장한다. 환경 변수 `VISION_HISTORY_DATABASE`로 파일 경로를 지정할 수 있다. 데모 주소에 접속할 수 있는 사람은 공유 기록을 조회하고 삭제할 수 있다.

서버는 SQLite 메모리 DB에 사진 선택, Vision 판독, 개발 DB 조회와 매칭 결과를 저장한다. 한국어 로그에서 같은 실행 번호로 각 단계를 찾는다. 로그에는 사진, 파일명, 라벨 원문을 남기지 않는다. 로그 파일도 남기려면 Spring Boot 실행 시 `--logging.file.name=.data/vision.log`를 붙인다.

`GET /vision/runs`는 최근 실행 50건을, `GET /vision/runs/diagnostics`는 최근 진단 150건을 반환한다. `runId`로 한 실행의 진단을 조회할 수 있다. 공개 주소를 열 때 `VISION_DIAGNOSTICS_VIEW_TOKEN`을 설정하면 진단 조회에는 `X-Vision-Debug-Key` 헤더가 필요하다. SQLite는 서버를 재시작할 때 초기화된다.

`npm ci`와 `npm run dev`로 Vite 화면을 확인할 수 있다. 사진 분석과 제품 조회는 Spring Boot가 제공한다.

## 라이선스

빌드의 `dependency-licenses.md`에 프런트엔드 번들 고지를 포함한다.

`public/sample.jpg`는 Wikimedia Commons의 Blueye 사진 원본이다. 사진에는 CC BY-SA 3.0을 적용한다. [사진 원본](https://commons.wikimedia.org/wiki/File:Bottle_of_Glenfiddich_12yo.jpg) · [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/)
