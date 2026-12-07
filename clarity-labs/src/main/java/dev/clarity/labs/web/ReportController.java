package dev.clarity.labs.web;

import dev.clarity.labs.domain.Observation;
import dev.clarity.labs.explanation.AiQuestionSelector;
import dev.clarity.labs.explanation.PatientExplainer;
import dev.clarity.labs.explanation.PatientExplainer.Explanation;
import dev.clarity.labs.extraction.DocumentExtractor;
import dev.clarity.labs.extraction.DocumentExtractor.ExtractedDocument;
import dev.clarity.labs.interpretation.LabInterpreter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class ReportController {
    private final DocumentExtractor extractor;
    private final LabInterpreter interpreter;
    private final PatientExplainer explainer;
    private final AiQuestionSelector ai;

    public ReportController(DocumentExtractor extractor, LabInterpreter interpreter,
                            PatientExplainer explainer, AiQuestionSelector ai) {
        this.extractor = extractor;
        this.interpreter = interpreter;
        this.explainer = explainer;
        this.ai = ai;
    }

    @GetMapping("/capabilities")
    Map<String, Boolean> capabilities() {
        return Map.of("aiAvailable", ai.available());
    }

    @PostMapping(path = "/extract", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ExtractedDocument extract(@RequestParam("report") MultipartFile report) throws InterruptedException {
        try {
            return extractor.extract(report);
        } catch (IOException unreadable) {
            throw new IllegalArgumentException("The file could not be opened. Try a fresh PDF, PNG, or JPEG.");
        }
    }

    @PostMapping(path = "/analyze", consumes = MediaType.APPLICATION_JSON_VALUE)
    Explanation analyze(@RequestBody AnalyzeRequest request) {
        if (!request.reviewed()) throw new IllegalArgumentException("Confirm the values and units before analyzing.");
        return explainer.explain(interpreter.interpret(request.observations()), request.useAi());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, String>> invalid(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(Map.of("message", error.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> malformed() {
        return ResponseEntity.badRequest().body(Map.of("message", "Check the submitted values and use decimal numbers."));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, String>> oversized() {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(Map.of("message", "Choose a file under 8 MB."));
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Map<String, String>> unavailable(IllegalStateException error) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", error.getMessage()));
    }

    public record AnalyzeRequest(boolean reviewed, boolean useAi, List<Observation> observations) {}
}
