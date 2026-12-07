package dev.clarity.labs.extraction;

import dev.clarity.labs.extraction.LabParser.Extraction;
import dev.clarity.labs.extraction.LabParser.PageText;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Service
public class DocumentExtractor {
    private static final byte[] PDF = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
    private static final byte[] JPEG = {(byte) 255, (byte) 216, (byte) 255};
    private static final int MAX_PIXELS = 24_000_000;
    private static final int MAX_PAGE_TEXT = 18_000;
    private static final int PDF_DPI = 180;

    private final LabParser parser;
    private final String tesseract = System.getenv().getOrDefault("OCR_COMMAND", "tesseract");
    private final Semaphore slots = new Semaphore(2);

    public DocumentExtractor(LabParser parser) {
        this.parser = parser;
    }

    public ExtractedDocument extract(MultipartFile file) throws IOException, InterruptedException {
        if (file.isEmpty()) throw new IllegalArgumentException("Choose a PDF, PNG, or JPEG first.");
        if (!slots.tryAcquire()) throw new IllegalStateException("The reader is busy. Try again in a moment.");
        try {
            byte[] bytes = file.getBytes();
            if (startsWith(bytes, PDF)) {
                return new ExtractedDocument("application/pdf", parser.parse(pdfPages(bytes)));
            }
            if (startsWith(bytes, PNG) || startsWith(bytes, JPEG)) {
                validateImage(bytes);
                String mediaType = startsWith(bytes, PNG) ? "image/png" : "image/jpeg";
                return new ExtractedDocument(mediaType, parser.parse(List.of(new PageText(1, "OCR", ocr(bytes)))));
            }
            throw new IllegalArgumentException("Choose a valid PDF, PNG, or JPEG.");
        } finally {
            slots.release();
        }
    }

    private List<PageText> pdfPages(byte[] bytes) throws IOException, InterruptedException {
        try (var document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) throw new IllegalArgumentException("Use an unlocked copy of the PDF.");
            if (document.getNumberOfPages() < 1 || document.getNumberOfPages() > 8) {
                throw new IllegalArgumentException("Upload a PDF with 1 to 8 pages.");
            }
            var renderer = new PDFRenderer(document);
            renderer.setSubsamplingAllowed(true);
            var stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            List<PageText> pages = new ArrayList<>();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = limit(stripper.getText(document));
                if (parser.hasSupportedValue(text)) {
                    pages.add(new PageText(page, "PDF text", text));
                    continue;
                }
                var box = document.getPage(page - 1).getCropBox();
                checkDimensions((long) Math.ceil(box.getWidth() * PDF_DPI / 72),
                        (long) Math.ceil(box.getHeight() * PDF_DPI / 72));
                var render = renderer.renderImageWithDPI(page - 1, PDF_DPI, ImageType.GRAY);
                var imageBytes = new ByteArrayOutputStream();
                ImageIO.write(render, "png", imageBytes);
                String ocrText;
                try {
                    ocrText = ocr(imageBytes.toByteArray());
                } catch (IllegalStateException unavailable) {
                    if (text.isBlank()) throw unavailable;
                    ocrText = "";
                }
                pages.add(ocrText.isBlank() ? new PageText(page, "PDF text", text)
                        : new PageText(page, "OCR", ocrText));
            }
            return pages;
        } catch (InvalidPasswordException exception) {
            throw new IllegalArgumentException("Use an unlocked copy of the PDF.");
        }
    }

    private void validateImage(byte[] bytes) throws IOException {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("This image could not be opened.");
            var reader = readers.next();
            try {
                reader.setInput(input);
                checkDimensions(reader.getWidth(0), reader.getHeight(0));
            } finally {
                reader.dispose();
            }
        }
    }

    private void checkDimensions(long width, long height) {
        if (width <= 0 || height <= 0 || width > 10_000 || height > 10_000 || width * height > MAX_PIXELS) {
            throw new IllegalArgumentException("The page image is too large. Try a smaller copy.");
        }
    }

    private String ocr(byte[] image) throws IOException, InterruptedException {
        Path dir = Files.createTempDirectory("clarity-ocr-");
        Path input = dir.resolve("report-image");
        Path output = dir.resolve("text");
        Process process = null;
        try {
            Files.write(input, image);
            var command = new ProcessBuilder(tesseract, input.toString(), "stdout", "-l", "eng", "--psm", "6")
                    .redirectOutput(output.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
            command.environment().put("OMP_THREAD_LIMIT", "1");
            try {
                process = command.start();
            } catch (IOException unavailable) {
                throw new IllegalStateException("Photo and scan processing requires local Tesseract OCR.");
            }
            if (!process.waitFor(14, TimeUnit.SECONDS)) {
                throw new IllegalArgumentException("Reading this image took too long. Try a clearer or smaller copy.");
            }
            if (process.exitValue() != 0) {
                throw new IllegalArgumentException("This image could not be read. Try another copy.");
            }
            try (var stream = Files.newInputStream(output)) {
                return limit(new String(stream.readNBytes(MAX_PAGE_TEXT * 4), StandardCharsets.UTF_8));
            }
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly().onExit().join();
            Files.deleteIfExists(output);
            Files.deleteIfExists(input);
            Files.deleteIfExists(dir);
        }
    }

    public record ExtractedDocument(String mediaType, Extraction extraction) {}

    private static boolean startsWith(byte[] bytes, byte[] signature) {
        return bytes.length >= signature.length && Arrays.equals(bytes, 0, signature.length, signature, 0, signature.length);
    }

    private static String limit(String text) {
        return text.substring(0, Math.min(MAX_PAGE_TEXT, text.length())).strip();
    }
}
