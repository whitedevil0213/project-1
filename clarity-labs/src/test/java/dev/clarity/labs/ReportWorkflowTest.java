package dev.clarity.labs;

import dev.clarity.labs.domain.LabTest;
import dev.clarity.labs.domain.Observation;
import dev.clarity.labs.extraction.LabParser;
import dev.clarity.labs.interpretation.LabInterpreter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ReportWorkflowTest {
    @Autowired MockMvc app;
    @Autowired LabParser parser;
    @Autowired LabInterpreter interpreter;

    @Test
    void textPdfExtractsThreeValuesAndKeepsEvidence() throws Exception {
        checkSample("cbc-ferritin.pdf", "PDF text");
    }

    @Test
    void photosAndScannedPdfProduceTheSameObservations() throws Exception {
        Assumptions.assumeTrue(tesseractInstalled(), "Tesseract OCR is required for this check.");
        checkSample("cbc-ferritin.jpg", "OCR");
        checkSample("cbc-ferritin-scan.pdf", "OCR");
    }

    private void checkSample(String name, String method) throws Exception {
        byte[] data = new ClassPathResource("static/samples/" + name).getContentAsByteArray();
        var report = new MockMultipartFile("report", name, "application/octet-stream", data);
        app.perform(multipart("/api/extract").file(report))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.extraction.pages[0].method").value(method))
                .andExpect(jsonPath("$.extraction.rows[0].suggested.value").value(10.2))
                .andExpect(jsonPath("$.extraction.rows[0].suggested.lower").value(12.0))
                .andExpect(jsonPath("$.extraction.rows[0].sources[0].page").value(1))
                .andExpect(jsonPath("$.extraction.rows[1].suggested.value").value(74))
                .andExpect(jsonPath("$.extraction.rows[2].suggested.value").value(8))
                .andExpect(jsonPath("$.extraction.rows[2].suggested.unit").value("ng/mL"));
    }

    @Test
    void reviewConfirmationIsRequired() throws Exception {
        app.perform(post("/api/analyze").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reviewed":false,"observations":[
                                  {"test":"HEMOGLOBIN","value":10.2,"unit":"g/dL","lower":12,"upper":15.5}
                                ]}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void confirmedValuesReturnEvidenceAndDiscussionQuestions() throws Exception {
        app.perform(post("/api/analyze").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reviewed":true,"observations":[
                                  {"test":"HEMOGLOBIN","value":10.2,"unit":"g/dL","lower":12,"upper":15.5},
                                  {"test":"MCV","value":74,"unit":"fL","lower":80,"upper":100},
                                  {"test":"FERRITIN","value":8,"unit":"ng/mL","lower":15,"upper":150}
                                ]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pattern").value("LOW_HEMOGLOBIN_AND_FERRITIN"))
                .andExpect(jsonPath("$.evidence[2].observation.value").value(8))
                .andExpect(jsonPath("$.causes[0]").isString())
                .andExpect(jsonPath("$.questions[0]").isString())
                .andExpect(jsonPath("$.aiUsed").value(false));
    }

    @Test
    void missingFerritinCannotSupportTheCombinedPattern() {
        var finding = interpreter.interpret(List.of(
                result(LabTest.HEMOGLOBIN, "102", "g/L", "120", "155"),
                result(LabTest.MCV, "74", "fL", "80", "100")));
        assertThat(finding.pattern()).isEqualTo(LabInterpreter.Pattern.LOW_HEMOGLOBIN_AND_MCV);
        assertThat(finding.evidence().get(2).state()).isEqualTo(LabInterpreter.State.MISSING);
    }

    @Test
    void missingRangesDoNotBecomeNormalResults() {
        var finding = interpreter.interpret(List.of(
                new Observation(LabTest.FERRITIN, new BigDecimal("8"), "µg/L", null, null)));
        assertThat(finding.pattern()).isEqualTo(LabInterpreter.Pattern.INCOMPLETE);
        assertThat(finding.evidence().get(2).state()).isEqualTo(LabInterpreter.State.NO_RANGE);
    }

    @Test
    void invalidUnitIsRejected() throws Exception {
        app.perform(post("/api/analyze").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reviewed":true,"observations":[
                                  {"test":"FERRITIN","value":8,"unit":"mg/dL","lower":15,"upper":150}
                                ]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void ambiguousRowsKeepTheCandidatesWithoutPrefilling() {
        var extraction = parser.parse(List.of(new LabParser.PageText(1, "OCR",
                "Ferritin 8 ng/mL 15 - 150\nFerritin 20 ng/mL 15 - 150")));
        assertThat(extraction.rows().get(2).suggested()).isNull();
        assertThat(extraction.rows().get(2).sources()).hasSize(2);
    }

    @Test
    void spoofedUploadIsRejected() throws Exception {
        var invalid = new MockMultipartFile("report", "report.pdf", "application/pdf", new byte[] { 1, 2, 3 });
        app.perform(multipart("/api/extract").file(invalid)).andExpect(status().isBadRequest());
    }

    private Observation result(LabTest test, String value, String unit, String lower, String upper) {
        return new Observation(test, new BigDecimal(value), unit, new BigDecimal(lower), new BigDecimal(upper));
    }

    private boolean tesseractInstalled() throws InterruptedException {
        try {
            String command = System.getenv().getOrDefault("OCR_COMMAND", "tesseract");
            var process = new ProcessBuilder(command, "--version")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            return process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (java.io.IOException unavailable) {
            return false;
        }
    }
}
