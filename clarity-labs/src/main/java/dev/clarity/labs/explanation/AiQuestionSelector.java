package dev.clarity.labs.explanation;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.clarity.labs.interpretation.LabInterpreter.Pattern;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
public class AiQuestionSelector {
    private final ObjectMapper json;
    private final String key = System.getenv().getOrDefault("OPENAI_API_KEY", "");
    private final String model = System.getenv().getOrDefault("OPENAI_MODEL", "gpt-4.1-mini");
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public AiQuestionSelector(ObjectMapper json) {
        this.json = json;
    }

    public boolean available() {
        return !key.isBlank();
    }

    public Optional<Integer> select(Pattern pattern, int questionCount) {
        if (!available()) return Optional.empty();
        // The model receives the rule category and question labels only.
        List<String> themes = switch (pattern) {
            case LOW_HEMOGLOBIN_AND_FERRITIN -> List.of("confirm the interpretation", "discuss possible causes");
            case LOW_FERRITIN -> List.of("confirm low iron stores", "discuss medical history and causes");
            case LOW_HEMOGLOBIN_AND_MCV -> List.of("discuss additional or prior tests", "discuss inflammation and history");
            default -> List.of("discuss the main finding");
        };
        String prompt = "Choose the first question topic for a patient-clinician conversation for category "
                + pattern.name() + ". The first " + themes.size() + " topics are " + themes
                + ". Any remaining topics are about missing applicable lab reference ranges. "
                + "Select one zero-based topic index from 0 through " + (questionCount - 1) + ". Reply with only that integer.";
        try {
            String body = json.writeValueAsString(Map.of(
                    "model", model, "input", prompt, "max_output_tokens", 32, "store", false));
            var request = HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/responses"))
                    .timeout(Duration.ofSeconds(6))
                    .header("Authorization", "Bearer " + key)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return Optional.empty();
            var result = json.readTree(response.body());
            if (!"completed".equals(result.path("status").asText())) return Optional.empty();
            for (var item : result.path("output")) {
                for (var part : item.path("content")) {
                    if (!"output_text".equals(part.path("type").asText())) continue;
                    String text = part.path("text").asText().strip();
                    if (!text.matches("[0-9]")) return Optional.empty();
                    int index = Integer.parseInt(text);
                    return index < questionCount ? Optional.of(index) : Optional.empty();
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | IllegalArgumentException unavailable) {
            return Optional.empty();
        }
        return Optional.empty();
    }
}
