package dev.clarity.labs.explanation;

import dev.clarity.labs.interpretation.LabInterpreter.Evidence;
import dev.clarity.labs.interpretation.LabInterpreter.Finding;
import dev.clarity.labs.interpretation.LabInterpreter.Pattern;
import dev.clarity.labs.interpretation.LabInterpreter.State;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class PatientExplainer {
    private static final List<String> IRON_CAUSES = List.of(
            "Blood loss, including heavy menstrual bleeding or bleeding from the digestive tract.",
            "Low intake of iron from food.",
            "Difficulty absorbing iron from food."
    );
    private static final List<Source> SOURCES = List.of(
            new Source("NHLBI · Iron-deficiency anemia", "https://www.nhlbi.nih.gov/health/anemia/iron-deficiency-anemia"),
            new Source("MedlinePlus · Ferritin blood test", "https://medlineplus.gov/lab-tests/ferritin-blood-test/")
    );
    private final AiQuestionSelector selector;

    public PatientExplainer(AiQuestionSelector selector) {
        this.selector = selector;
    }

    public Explanation explain(Finding finding, boolean useAi) {
        Content content = content(finding.pattern());
        List<String> questions = new ArrayList<>(content.questions());
        for (Evidence evidence : finding.evidence()) {
            if (evidence.state() == State.NO_RANGE) {
                questions.add("What is the lab’s applicable reference range for " + evidence.test().label() + "?");
            }
        }
        boolean aiUsed = false;
        if (useAi && questions.size() > 1) {
            var priority = selector.select(finding.pattern(), questions.size());
            if (priority.isPresent()) {
                questions.addFirst(questions.remove((int) priority.get()));
                aiUsed = true;
            }
        }
        return new Explanation(finding.pattern(), content.title(), content.summary(), finding.evidence(),
                content.causes(), List.copyOf(questions), SOURCES, aiUsed);
    }

    private Content content(Pattern pattern) {
        return switch (pattern) {
            case LOW_HEMOGLOBIN_AND_FERRITIN -> new Content("A pattern consistent with iron deficiency anemia",
                    "Hemoglobin and ferritin are below the entered reference ranges. Low ferritin can indicate low iron stores. Together, these results make iron deficiency a possible explanation for the low hemoglobin.",
                    IRON_CAUSES, List.of(
                    "Do these results and my history support iron deficiency anemia?",
                    "Is there a reason to investigate blood loss, diet, or iron absorption in my case?"));
            case LOW_FERRITIN -> new Content("Low ferritin may point to low iron stores",
                    "Ferritin is below the entered reference range. Whether anemia is also present depends on an interpretable hemoglobin result and your clinical context.",
                    IRON_CAUSES, List.of(
                    "Does the low ferritin indicate iron deficiency in my case?",
                    "Which parts of my history could help explain low iron stores?"));
            case LOW_HEMOGLOBIN_AND_MCV -> new Content("Low hemoglobin and smaller red blood cells",
                    "The entered results show low hemoglobin and a low average red blood cell size. Iron deficiency is one possibility. Other conditions can produce a similar pattern. Ferritin can be harder to interpret during inflammation.",
                    List.of("Iron deficiency", "An inherited hemoglobin condition, such as thalassemia",
                            "Some chronic inflammatory conditions"),
                    List.of("Would a ferritin result, other iron tests, or a prior CBC help clarify the pattern?",
                            "Could inflammation or my personal or family history affect how these results are interpreted?"));
            case LOW_HEMOGLOBIN -> new Content("Hemoglobin is below the entered range",
                    "Low hemoglobin can be a sign of anemia. The available results leave the cause uncertain.",
                    List.of(), List.of("Would the complete CBC, my symptoms, and other tests help identify the cause?"));
            case OTHER_OUTSIDE_RANGE -> new Content("One or more values are outside the entered ranges",
                    "The evidence below shows which values are outside the entered ranges. A clinician can interpret them alongside the rest of the report, your history, and any symptoms.",
                    List.of(), List.of("What might explain the values outside the reference ranges in my case?"));
            case WITHIN_RANGES -> new Content("The three values are within their entered ranges",
                    "The reviewed hemoglobin, MCV, and ferritin fall within the entered intervals. This comparison covers these three results. Symptoms and other parts of the report may still need review.",
                    List.of(), List.of("If I still have symptoms, what other information would help explain them?"));
            case INCOMPLETE -> new Content("More information would help interpret this report",
                    "Some values or reference ranges are missing. The evidence below shows which results could be compared with an entered range.",
                    List.of(), List.of("Are the missing results available, and would they help answer my question?"));
        };
    }

    private record Content(String title, String summary, List<String> causes, List<String> questions) {}
    public record Source(String title, String url) {}
    public record Explanation(Pattern pattern, String title, String summary, List<Evidence> evidence,
                              List<String> causes, List<String> questions, List<Source> sources, boolean aiUsed) {}
}
