package app.vision.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import app.vision.dto.AnalysisResult;
import app.vision.dto.BottleLabel;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.content.Media;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;
import tools.jackson.core.JacksonException;

@Component
@ConditionalOnProperty(name = "spring.ai.model.chat", havingValue = "openai")
public class OpenAiVisionClient {

	private final ChatClient chatClient;
	private final String prompt;
	private final BeanOutputConverter<BottleLabel> output = new BeanOutputConverter<>(BottleLabel.class);
	private final String model;
	private final int maxOutputTokens;

	OpenAiVisionClient(ChatClient.Builder builder, @Value("classpath:prompts/bottle-label.txt") Resource prompt,
		@Value("${spring.ai.openai.responses.model}") String model,
		@Value("${spring.ai.openai.responses.max-output-tokens}") int maxOutputTokens) throws IOException {
		this.chatClient = builder.build();
		this.prompt = prompt.getContentAsString(StandardCharsets.UTF_8);
		this.model = model;
		this.maxOutputTokens = maxOutputTokens;
	}

	public AnalysisResult.Request request(int imageBytes) {
		return new AnalysisResult.Request(model, "/v1/responses", prompt, output.getJsonSchemaMap(),
			MimeTypeUtils.IMAGE_JPEG_VALUE, imageBytes, maxOutputTokens, false);
	}

	public AnalysisResult.Response analyze(byte[] image) {
		var media = Media.builder()
			.mimeType(MimeTypeUtils.IMAGE_JPEG)
			.data(new ByteArrayResource(image))
			.build();
		var response = chatClient.prompt()
			.options(OpenAiResponsesChatOptions.builder().outputSchema(output.getJsonSchema()))
			.user(request -> request.text(prompt).media(media))
			.call()
			.chatResponse();
		var metadata = response.getMetadata();
		var usage = metadata.getUsage();
		var generation = response.getResult();
		var tokens = usage == null ? null : new AnalysisResult.Usage(usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens());
		String raw = generation == null ? null : generation.getOutput().getText();
		return new AnalysisResult.Response(metadata.getId(), metadata.getModel(), metadata.get("openai.responses.status"),
			generation == null ? null : generation.getMetadata().getFinishReason(),
			generation == null ? null : generation.getMetadata().get("refusal"), tokens, raw, parseLabel(raw));
	}

	private BottleLabel parseLabel(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		try {
			return output.convert(raw);
		} catch (JacksonException malformedOutput) {
			// Keep the unparsed response available in the originating history entry.
			return null;
		}
	}
}
