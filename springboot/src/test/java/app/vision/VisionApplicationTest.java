package app.vision;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import app.vision.dto.AnalysisResult;
import app.vision.dto.BottleLabel;
import app.vision.dto.ProductMatch;
import app.vision.repository.VisionDiagnostics;
import app.vision.repository.VisionHistory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
	"vision.diagnostics.view-token=vision-diagnostics-test",
	"vision.history.database=:memory:",
	"spring.ai.model.chat=none"
})
@AutoConfigureMockMvc
class VisionApplicationTest {

	@Autowired
	MockMvc mvc;
	@Autowired
	VisionDiagnostics diagnostics;
	@Autowired
	VisionHistory history;

	@Test
	@DisplayName("애플리케이션 컨텍스트를 띄울 때 오류 없이 기동한다")
	void 컨텍스트를_띄울_수_있다() {
	}

	@Test
	@DisplayName("Vision 페이지와 정적 파일을 제공한다")
	void 비전_페이지와_정적_파일을_제공한다() throws Exception {
		mvc.perform(get("/vision"))
			.andExpect(status().isOk())
			.andExpect(content().string(containsString("data-asset-base=\"/vision-assets/\"")))
			.andExpect(content().string(containsString("data-run-log=\"/vision/runs\"")))
			.andExpect(content().string(containsString("data-analyze=\"/vision/analyze\"")))
			.andExpect(content().string(containsString("data-history=\"/vision/history\"")))
			.andExpect(content().string(containsString("/vision-assets/assets/vision.js")))
			.andExpect(content().string(containsString("/vision-assets/assets/vision.css")));

		mvc.perform(get("/vision-assets/assets/vision.js")).andExpect(status().isOk());
		mvc.perform(get("/vision-assets/assets/vision.css")).andExpect(status().isOk());
	}

	@Test
	@DisplayName("JPEG가 아닌 업로드는 Vision을 호출하기 전에 거부한다")
	void 사진_분석은_JPEG를_요구한다() throws Exception {
		var photo = new MockMultipartFile("photo", "example.jpg", "image/jpeg", new byte[] {1, 2, 3, 4});
		mvc.perform(multipart("/vision/analyze").file(photo)
				.param("runId", "6b610cf2-fd61-4127-9317-5ca91b6a8710"))
			.andExpect(status().isBadRequest());
	}

	@Test
	@DisplayName("Vision 설정이 없어도 실패한 분석의 ID와 결과를 반환한다")
	void Vision_실패도_히스토리에_남길_수_있다() throws Exception {
		String runId = UUID.randomUUID().toString();
		var photo = new MockMultipartFile("photo", "example.jpg", "image/jpeg", new byte[] {-1, -40, -1, 1});
		mvc.perform(multipart("/vision/analyze").file(photo).param("runId", runId))
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.workflow.runId").value(runId))
			.andExpect(jsonPath("$.workflow.request").doesNotExist())
			.andExpect(jsonPath("$.match.products.length()").value(0))
			.andExpect(jsonPath("$.error").value(containsString("Vision 설정")));
	}

	@Test
	@DisplayName("서로 다른 요청에서 사진과 분석 상세를 읽고 공유 기록을 삭제한다")
	void 분석을_공유하고_사진까지_삭제한다() throws Exception {
		String runId = UUID.randomUUID().toString();
		byte[] jpeg = {-1, -40, -1, 1};
		var photo = new MockMultipartFile("photo", "example.jpg", "image/jpeg", jpeg);
		mvc.perform(multipart("/vision/analyze").file(photo).param("runId", runId).param("source", "CAMERA"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(header().string("X-Vision-History-Saved", "true"));
		mvc.perform(post("/vision/runs/events").contentType(MediaType.APPLICATION_JSON).content("""
			{"runId":"%s","source":"CAMERA","phase":"IMAGE_READY","elapsedMs":5,"width":640,"height":800}
			""".formatted(runId))).andExpect(status().isNoContent());
		mvc.perform(post("/vision/runs").contentType(MediaType.APPLICATION_JSON).content("""
			{"id":"%s","source":"CAMERA","status":"FAILED","durationMs":88,"steps":[{"id":"VISION","status":"FAILED"}]}
			""".formatted(runId))).andExpect(status().isNoContent());

		mvc.perform(get("/vision/history"))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store"))
			.andExpect(jsonPath("$[?(@.id == '%s')].source", runId).value("CAMERA"));
		mvc.perform(get("/vision/history/{id}", runId))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.summary.status").value("FAILED"))
			.andExpect(jsonPath("$.analysis.workflow.runId").value(runId))
			.andExpect(jsonPath("$.browser.run.durationMs").value(88))
			.andExpect(jsonPath("$.browser.events[0].phase").value("IMAGE_READY"));
		mvc.perform(get("/vision/history/{id}/photo", runId))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store"))
			.andExpect(content().contentType(MediaType.IMAGE_JPEG))
			.andExpect(content().bytes(jpeg));

		mvc.perform(delete("/vision/history/{id}", runId)).andExpect(status().isNoContent());
		mvc.perform(get("/vision/history/{id}", runId)).andExpect(status().isNotFound());
		mvc.perform(get("/vision/history/{id}/photo", runId)).andExpect(status().isNotFound());
		mvc.perform(get("/vision/history"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[?(@.id == '%s')]", runId).isEmpty());
	}

	@Test
	@DisplayName("공유 상세에서 판독 요청, 원문 응답, 조회 결과를 확인한다")
	void 공유_상세에_분석_데이터를_남긴다() throws Exception {
		var id = UUID.randomUUID();
		var match = new ProductMatch(true, List.of(new ProductMatch.ProductLink("샘플 제품", "https://bottle-note.com/alcohols/123")));
		var request = new AnalysisResult.Request("test-model", "/v1/responses", "라벨을 읽어 주세요.",
			Map.of("type", "object"), "image/jpeg", 4, 700, false);
		var response = new AnalysisResult.Response("test-response", "test-model", "completed", null, null,
			new AnalysisResult.Usage(100, 20, 120), "판독 응답 원문", new BottleLabel(true, true, "Sample", "샘플", "SAMPLE"));
		var search = new AnalysisResult.Search("Sample", List.of("sample"), List.of("sample"));
		var workflow = new AnalysisResult.Workflow(id, request, response, search, List.of());
		history.save(id, Instant.now(), "GALLERY", 120, new byte[] {-1, -40, -1, 1},
			new AnalysisResult(200, match, workflow, null));

		mvc.perform(get("/vision/history/{id}", id))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.summary.status").value("MATCH"))
			.andExpect(jsonPath("$.summary.products[0].productUrl").value("https://bottle-note.com/alcohols/123"))
			.andExpect(jsonPath("$.analysis.workflow.request.prompt").value("라벨을 읽어 주세요."))
			.andExpect(jsonPath("$.analysis.workflow.response.output").value("판독 응답 원문"))
			.andExpect(jsonPath("$.analysis.workflow.search.query").value("Sample"));
	}

	@Test
	@DisplayName("실행 기록을 같은 ID로 다시 보내면 한 번만 저장하고 JSON으로 조회한다")
	void 워크플로우_실행_기록을_저장하고_조회한다() throws Exception {
		String run = """
			{"id":"6b610cf2-fd61-4127-9317-5ca91b6a8710","source":"GALLERY","status":"SUCCEEDED",
			 "branch":"MATCH","durationMs":14,"steps":[{"id":"INPUT","status":"SUCCEEDED"},
			 {"id":"VISION","status":"SUCCEEDED"},
			 {"id":"RESULT","status":"SUCCEEDED"}]}
			""";

		for (int attempt = 0; attempt < 2; attempt++) {
			mvc.perform(post("/vision/runs").contentType(MediaType.APPLICATION_JSON).content(run))
				.andExpect(status().isNoContent());
		}
		mvc.perform(get("/vision/runs").header("X-Vision-Debug-Key", "vision-diagnostics-test"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].receivedAt").exists())
			.andExpect(jsonPath("$[0].run.source").value("GALLERY"))
			.andExpect(jsonPath("$[0].run.branch").value("MATCH"))
			.andExpect(jsonPath("$[0].run.durationMs").value(14))
			.andExpect(jsonPath("$[0].run.steps[1].id").value("VISION"));
	}

	@Test
	@DisplayName("단계가 없는 실행 기록은 거부한다")
	void 단계가_없는_실행_기록을_거부한다() throws Exception {
		mvc.perform(post("/vision/runs").contentType(MediaType.APPLICATION_JSON).content("""
			{"id":"d05374c9-1c9a-4c95-8c00-e22d38e3f0ad","source":"SAMPLE","status":"SUCCEEDED","durationMs":0,"steps":[]}
			""")).andExpect(status().isBadRequest());
	}

	@Test
	@DisplayName("사진 준비 진단을 SQLite에서 읽고 조회 키가 없으면 접근을 막는다")
	void 진단_로그에_한국어_메시지를_남긴다() throws Exception {
		String runId = "d05374c9-1c9a-4c95-8c00-e22d38e3f0ad";
		mvc.perform(post("/vision/runs/events").contentType(MediaType.APPLICATION_JSON).content("""
			{"runId":"%s","source":"CAMERA","phase":"IMAGE_READY","elapsedMs":550,"width":1200,"height":1800}
			""".formatted(runId))).andExpect(status().isNoContent());
		mvc.perform(get("/vision/runs/diagnostics")).andExpect(status().isNotFound());
		mvc.perform(get("/vision/runs")).andExpect(status().isNotFound());
		mvc.perform(get("/vision/runs/diagnostics").queryParam("runId", runId)
				.header("X-Vision-Debug-Key", "vision-diagnostics-test"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].kind").value("BROWSER"))
			.andExpect(jsonPath("$[0].message").value(containsString("이미지 읽음 · 해상도 1200 × 1800 (시작 후 550 ms)")))
			.andExpect(jsonPath("$[0].data.text").doesNotExist());
	}

	@Test
	@DisplayName("진행 상황은 지정한 실행의 상태만 순서대로 반환한다")
	void 진행_상황에_진단_데이터를_노출하지_않는다() throws Exception {
		UUID runId = UUID.randomUUID();
		diagnostics.record(runId, VisionDiagnostics.Kind.VISION, "판독 시작", Map.of("outcome", "START"));
		diagnostics.record(UUID.randomUUID(), VisionDiagnostics.Kind.VISION, "다른 실행 실패", Map.of("outcome", "FAILED"));
		diagnostics.record(runId, VisionDiagnostics.Kind.VISION, "판독 완료", Map.of("outcome", "READ", "model", "test-model"));
		diagnostics.record(runId, VisionDiagnostics.Kind.CATALOG, "조회 완료", Map.of("outcome", "MATCH", "rows", 12));

		mvc.perform(get("/vision/progress").queryParam("runId", runId.toString()))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store"))
			.andExpect(content().json("[\"READING\",\"READ\",\"SEARCHING\",\"SEARCHED\"]"));
		mvc.perform(get("/vision/progress").queryParam("runId", UUID.randomUUID().toString()))
			.andExpect(status().isOk())
			.andExpect(content().json("[]"));
	}
}
