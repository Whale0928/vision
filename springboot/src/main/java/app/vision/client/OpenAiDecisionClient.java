package app.vision.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import app.vision.dto.PhotoDecision;
import com.openai.errors.OpenAIException;
import com.openai.errors.OpenAIServiceException;
import org.springframework.ai.chat.messages.part.MediaPart;
import org.springframework.ai.content.Media;
import org.springframework.ai.decision.DecisionModel;
import org.springframework.ai.decision.DecisionPrompt;
import org.springframework.ai.decision.DecisionResponse;
import org.springframework.ai.decision.answer.ChoiceAnswer;
import org.springframework.ai.decision.answer.RefusalAnswer;
import org.springframework.ai.decision.question.ChoiceQuestion;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;

@Component
@ConditionalOnProperty(name = "spring.ai.model.decision", havingValue = "openai")
public class OpenAiDecisionClient {
	private static final String ASSESSMENT = "photo_quality";

	private final DecisionModel decisionModel;
	private final String model;
	private final ChoiceQuestion question;

	OpenAiDecisionClient(DecisionModel decisionModel, @Value("${spring.ai.openai.decision.model}") String model,
		@Value("classpath:prompts/photo-quality.txt") Resource instructions) throws IOException {
		this.decisionModel = decisionModel;
		this.model = model;
		this.question = ChoiceQuestion.of(instructions.getContentAsString(StandardCharsets.UTF_8).strip(),
			"READY", "NO_BOTTLE", "UNREADABLE_LABEL", "UNCERTAIN");
	}

	public PhotoDecision evaluate(byte[] image) {
		var media = Media.builder().mimeType(MimeTypeUtils.IMAGE_JPEG).data(new ByteArrayResource(image)).build();
		var prompt = DecisionPrompt.builder().content(MediaPart.of(media)).question(ASSESSMENT, question).build();
		long started = System.nanoTime();
		DecisionResponse response;
		try {
			response = decisionModel.call(prompt);
		} catch (OpenAIServiceException failure) {
			return failed(started, "HTTP " + failure.statusCode());
		} catch (OpenAIException failure) {
			return failed(started, failure.getClass().getSimpleName());
		} catch (IllegalArgumentException | IllegalStateException failure) {
			return failed(started, "INVALID_ANSWER");
		}

		var metadata = response.getMetadata();
		var usage = metadata.getUsage();
		var answer = response.getAnswers().get(ASSESSMENT);
		var returnedModel = metadata.getModel() == null ? model : metadata.getModel();
		var inputTokens = usage == null ? null : usage.getPromptTokens();
		if (answer instanceof ChoiceAnswer choice && question.getOptions().containsKey(choice.getValue())) {
			return new PhotoDecision(returnedModel, question.getText(), metadata.getId(), elapsed(started),
				choice.getValue(), choice.getConfidence(), choice.getProbabilities(), inputTokens, null);
		}
		return new PhotoDecision(returnedModel, question.getText(), metadata.getId(), elapsed(started),
			null, null, Map.of(), inputTokens, answer instanceof RefusalAnswer ? "REFUSED" : "INVALID_ANSWER");
	}

	private PhotoDecision failed(long started, String error) {
		return new PhotoDecision(model, question.getText(), null, elapsed(started), null, null, Map.of(), null, error);
	}

	private static long elapsed(long started) {
		return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
	}
}
