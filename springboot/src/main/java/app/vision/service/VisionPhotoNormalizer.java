package app.vision.service;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.Semaphore;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import io.github.valuya.heic.HeicDecodingOptions;
import io.github.valuya.heic.HeicFormatException;
import io.github.valuya.heic.HeicImage;
import io.github.valuya.heic.PixelRegion;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class VisionPhotoNormalizer {
	private static final int MAX_HEIC_EDGE = 10_000;
	private static final long MAX_HEIC_PIXELS = 50_000_000;
	private static final int JPEG_MAX_EDGE = 1800;
	private static final HeicDecodingOptions HEIC_OPTIONS = HeicDecodingOptions.DEFAULT
		.withMaxPixelCount(MAX_HEIC_PIXELS).withParallel(false);

	private final Semaphore heicSlot = new Semaphore(1);

	public byte[] normalize(byte[] image) throws IOException {
		if (image.length >= 4 && image[0] == (byte) 0xFF && image[1] == (byte) 0xD8 && image[2] == (byte) 0xFF) {
			return image;
		}
		if (!HeicImage.canLoad(image)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A JPEG or HEIC photo is required");
		}
		if (!heicSlot.tryAcquire()) {
			throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Another HEIC photo is being converted");
		}
		try {
			return encodeJpeg(decodeHeic(image));
		} catch (HeicFormatException failure) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "HEIC photo could not be converted");
		} finally {
			heicSlot.release();
		}
	}

	private static BufferedImage decodeHeic(byte[] input) {
		HeicImage photo = HeicImage.load(input, HEIC_OPTIONS);
		int width = photo.getWidth();
		int height = photo.getHeight();
		if (width < 1 || height < 1 || Math.max(width, height) > MAX_HEIC_EDGE || (long) width * height > MAX_HEIC_PIXELS) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "HEIC photo dimensions exceed the limit");
		}

		var original = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		int[] pixels = ((DataBufferInt) original.getRaster().getDataBuffer()).getData();
		photo.decodeArgb(PixelRegion.ofSize(width, height), pixels, 0, width);

		double scale = Math.min(1.0, (double) JPEG_MAX_EDGE / Math.max(width, height));
		int targetWidth = Math.max(1, (int) Math.round(width * scale));
		int targetHeight = Math.max(1, (int) Math.round(height * scale));
		var resized = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
		var graphics = resized.createGraphics();
		try {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
			graphics.drawImage(original, 0, 0, targetWidth, targetHeight, Color.WHITE, null);
		} finally {
			graphics.dispose();
		}
		return resized;
	}

	private static byte[] encodeJpeg(BufferedImage photo) throws IOException {
		var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		var bytes = new ByteArrayOutputStream();
		try (var output = new MemoryCacheImageOutputStream(bytes)) {
			writer.setOutput(output);
			var params = writer.getDefaultWriteParam();
			params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			params.setCompressionQuality(0.9f);
			writer.write(null, new IIOImage(photo, null, null), params);
			output.flush();
		} finally {
			writer.dispose();
		}
		return bytes.toByteArray();
	}
}
