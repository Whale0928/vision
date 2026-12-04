package app.vision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.UUID;

import javax.imageio.ImageIO;

import app.vision.client.OpenAiVisionClient;
import app.vision.dto.AnalysisResult;
import app.vision.dto.BottleLabel;
import com.openai.errors.OpenAIException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.decision.DecisionPrompt;
import org.springframework.ai.decision.DecisionResponse;
import org.springframework.ai.decision.DecisionResponseMetadata;
import org.springframework.ai.decision.answer.ChoiceAnswer;
import org.springframework.ai.openai.OpenAiDecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
	"spring.ai.model.chat=none",
	"spring.ai.model.decision=openai",
	"spring.ai.openai.api-key=decision-test",
	"vision.history.database=:memory:"
})
@AutoConfigureMockMvc
class VisionDecisionFlowTest {
	@Autowired
	MockMvc mvc;

	@MockitoBean
	OpenAiDecisionModel decisions;

	@MockitoBean
	OpenAiVisionClient vision;

	@BeforeEach
	void setUpVision() {
		when(vision.request(anyInt())).thenReturn(new AnalysisResult.Request("test-vision", "/v1/responses",
			"Vision 요청", Map.of(), "image/jpeg", 4, 700, false));
		when(vision.analyze(any(byte[].class))).thenReturn(new AnalysisResult.Response("response-id", "test-vision",
			"completed", null, null, null, "Vision 응답", new BottleLabel(false, false, "", "", "")));
	}

	@Test
	void Decisions에서_부적합하다고_판정해도_Vision을_호출하고_두_응답을_보관한다() throws Exception {
		when(decisions.call(any(DecisionPrompt.class))).thenAnswer(invocation ->
			DecisionResponse.builder(invocation.getArgument(0))
				.metadata(DecisionResponseMetadata.builder().id("decision-id").model("gpt-6-luna").build())
				.answer("photo_quality", ChoiceAnswer.builder().value("NO_BOTTLE")
					.confidence(0.92).probabilities(Map.of("NO_BOTTLE", 0.95, "UNCERTAIN", 0.05)).build())
				.build());
		var id = UUID.randomUUID();

		mvc.perform(multipart("/vision/analyze").file(jpeg()).param("runId", id.toString()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.workflow.decision.choice").value("NO_BOTTLE"))
			.andExpect(jsonPath("$.workflow.decision.confidence").value(0.92))
			.andExpect(jsonPath("$.workflow.response.output").value("Vision 응답"));

		var order = inOrder(decisions, vision);
		order.verify(decisions).call(any(DecisionPrompt.class));
		order.verify(vision).analyze(any(byte[].class));
		mvc.perform(get("/vision/history/{id}", id))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.analysis.workflow.decision.requestId").value("decision-id"))
			.andExpect(jsonPath("$.analysis.workflow.decision.probabilities.NO_BOTTLE").value(0.95))
			.andExpect(jsonPath("$.analysis.workflow.response.output").value("Vision 응답"));
		mvc.perform(get("/vision/progress").param("runId", id.toString()))
			.andExpect(content().json("""
				["CHECKING_PHOTO","PHOTO_CHECKED","READING","UNREADABLE"]
				"""));
	}

	@Test
	void Decisions_호출이_실패해도_Vision_결과와_실패_정보를_반환한다() throws Exception {
		when(decisions.call(any(DecisionPrompt.class))).thenThrow(new OpenAIException("test connection failure"));
		var id = UUID.randomUUID();

		mvc.perform(multipart("/vision/analyze").file(jpeg()).param("runId", id.toString()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.workflow.decision.error").value("OpenAIException"))
			.andExpect(jsonPath("$.workflow.decision.choice").doesNotExist())
			.andExpect(jsonPath("$.workflow.response.output").value("Vision 응답"));
		mvc.perform(get("/vision/progress").param("runId", id.toString()))
			.andExpect(content().json("""
				["CHECKING_PHOTO","PHOTO_CHECK_FAILED","READING","UNREADABLE"]
				"""));
	}

	@Test
	void HEIC_미리보기는_분석이나_히스토리_저장_없이_JPEG를_반환한다() throws Exception {
		var history = mvc.perform(get("/vision/history")).andReturn().getResponse().getContentAsString();

		try (var original = getClass().getResourceAsStream("/photos/label.heic")) {
			var preview = mvc.perform(multipart("/vision/photo-preview")
				.file(new MockMultipartFile("photo", "label.heic", "image/heic", original)))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(content().contentType("image/jpeg"))
				.andReturn().getResponse().getContentAsByteArray();
			var image = ImageIO.read(new ByteArrayInputStream(preview));
			assertEquals(1800, image.getWidth());
			assertEquals(900, image.getHeight());
		}
		verifyNoInteractions(decisions, vision);
		mvc.perform(get("/vision/history")).andExpect(content().json(history));
	}

	@Test
	void HEIC를_변환한_JPEG로_분석하고_같은_사진을_히스토리에_저장한다() throws Exception {
		when(decisions.call(any(DecisionPrompt.class))).thenThrow(new OpenAIException("test connection failure"));
		var id = UUID.randomUUID();

		try (var original = getClass().getResourceAsStream("/photos/label.heic")) {
			mvc.perform(multipart("/vision/analyze")
				.file(new MockMultipartFile("photo", "label.heic", "image/heic", original)).param("runId", id.toString()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.workflow.decision.error").value("OpenAIException"));
		}

		var capture = ArgumentCaptor.forClass(byte[].class);
		verify(vision).analyze(capture.capture());
		byte[] normalized = capture.getValue();
		var resized = ImageIO.read(new ByteArrayInputStream(normalized));
		assertEquals(1800, resized.getWidth());
		assertEquals(900, resized.getHeight());
		mvc.perform(get("/vision/history/{id}/photo", id))
			.andExpect(status().isOk())
			.andExpect(content().contentType("image/jpeg"))
			.andExpect(content().bytes(normalized));
	}

	private static MockMultipartFile jpeg() {
		return new MockMultipartFile("photo", "label.jpg", "image/jpeg", new byte[] {-1, -40, -1, 1});
	}
}
