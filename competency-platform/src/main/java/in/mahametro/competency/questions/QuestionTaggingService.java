package in.mahametro.competency.questions;

import in.mahametro.competency.framework.CompetencyTopic;
import in.mahametro.competency.framework.CompetencyTopicRepository;
import in.mahametro.competency.framework.SubCompetency;
import in.mahametro.competency.framework.SubCompetencyRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Places an item in the competency structure (SRS QB-01): sub-competency, topic, sub-topic, DoD and content
 * category. Used by the question editor and by the bulk tagging page for items already in the bank.
 * DoD and target level are the same number (ruling X2), so setting one sets the other.
 */
@Service
public class QuestionTaggingService {

    /** Content categories of SRS 6.1, stored key to label. */
    public static final Map<String, String> CONTENT_CATEGORIES;

    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("basic_concept", "Basic concept");
        m.put("formula", "Formula based");
        m.put("sjt", "Situation based (SJT)");
        m.put("scenario", "Real-time scenario");
        m.put("safety", "Safety");
        m.put("procedure", "Procedure / SOP");
        m.put("equipment", "Equipment and fault finding");
        CONTENT_CATEGORIES = java.util.Collections.unmodifiableMap(m);
    }

    private final SubCompetencyRepository subCompetencies;
    private final CompetencyTopicRepository topics;
    private final ItemCodeService itemCodes;

    public QuestionTaggingService(SubCompetencyRepository subCompetencies, CompetencyTopicRepository topics,
                                  ItemCodeService itemCodes) {
        this.subCompetencies = subCompetencies;
        this.topics = topics;
        this.itemCodes = itemCodes;
    }

    public List<SubCompetency> subsFor(String competencyCode) {
        return competencyCode == null ? List.of() : subCompetencies.findByCompetencyCodeOrderBySeqAsc(competencyCode);
    }

    /** Active topics and sub-topics of every sub-competency of the competency, by sub-competency code. */
    public Map<String, List<CompetencyTopic>> topicsBySub(String competencyCode) {
        Map<String, List<CompetencyTopic>> out = new LinkedHashMap<>();
        for (SubCompetency sub : subsFor(competencyCode)) {
            List<CompetencyTopic> list = topics.findBySubCompetencyCodeOrderByCodeAsc(sub.getCode()).stream()
                    .filter(CompetencyTopic::isActive)
                    .toList();
            if (!list.isEmpty()) {
                out.put(sub.getCode(), list);
            }
        }
        return out;
    }

    /**
     * Checks and applies the tags. Nothing is changed when a check fails. Does not save the item.
     *
     * @param dod the DoD (= target level), or null to leave it as it is
     * @return an error to show, or null when the tags were applied
     */
    public String apply(Question q, String subCode, Long topicId, Long subTopicId, Integer dod, String category,
                        String actorEmpId) {
        String cat = category == null || category.isBlank() ? null : category.trim().toLowerCase(Locale.ROOT);
        if (cat != null && !CONTENT_CATEGORIES.containsKey(cat)) {
            return "Unknown content category '" + category + "'.";
        }
        Integer level = dod == null ? null : Math.max(1, Math.min(5, dod));

        if (subCode == null || subCode.isBlank()) {
            if (topicId != null || subTopicId != null) {
                return "Choose the sub-competency before a topic.";
            }
            q.setSubCompetencyCode(null);
            q.setTopicId(null);
            q.setSubTopicId(null);
            q.setContentCategory(cat);
            if (level != null) setLevel(q, level);
            return null;
        }

        SubCompetency sub = subCompetencies.findById(subCode.trim()).orElse(null);
        if (sub == null || !sub.getCompetencyCode().equalsIgnoreCase(q.getCompetencyCode())) {
            return "Sub-competency " + subCode + " does not belong to competency " + q.getCompetencyCode() + ".";
        }
        int effective = level != null ? level : (q.getDod() != null ? q.getDod() : q.getTargetLevel());
        if (effective > sub.getMaxDod()) {
            return "DoD " + effective + " is above the maximum DoD " + sub.getMaxDod() + " set for " + sub.getCode()
                    + " (SRS FR-28). Lower the DoD or raise the sub-competency's maximum first.";
        }
        if (topicId != null) {
            CompetencyTopic topic = topics.findById(topicId).orElse(null);
            if (topic == null || !topic.getSubCompetencyCode().equals(sub.getCode()) || topic.isSubTopic()) {
                return "That topic is not a topic of " + sub.getCode() + ".";
            }
        }
        if (subTopicId != null) {
            CompetencyTopic st = topics.findById(subTopicId).orElse(null);
            if (topicId == null || st == null || !topicId.equals(st.getParentId())) {
                return "That sub-topic is not under the chosen topic.";
            }
        }

        q.setSubCompetencyCode(sub.getCode());
        q.setTopicId(topicId);
        q.setSubTopicId(subTopicId);
        q.setContentCategory(cat);
        setLevel(q, effective);
        itemCodes.assignIfNeeded(q, actorEmpId);
        return null;
    }

    private static void setLevel(Question q, int level) {
        q.setDod(level);
        q.setTargetLevel(level);
        q.setDifficultyBand(level <= 2 ? "easy" : (level == 3 ? "medium" : "hard"));
    }
}
