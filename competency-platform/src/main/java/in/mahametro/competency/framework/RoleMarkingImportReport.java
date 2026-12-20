package in.mahametro.competency.framework;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Result of reading a role-marking workbook: counts per role family, warnings and rejected cells. */
public class RoleMarkingImportReport implements java.io.Serializable {

    /** Counts for one role-family column. */
    public static class FamilyCounts implements java.io.Serializable {
        private int marked;
        private int required;
        private int changed;
        private int unchanged;
        private int overMaxDod;

        public int getMarked() { return marked; }
        public int getRequired() { return required; }
        public int getChanged() { return changed; }
        public int getUnchanged() { return unchanged; }
        public int getOverMaxDod() { return overMaxDod; }
    }

    private final String batch;
    private final boolean dryRun;
    private final Map<String, FamilyCounts> families = new LinkedHashMap<>();
    private final List<String> warnings = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private int subRowsRead;

    public RoleMarkingImportReport(String batch, boolean dryRun) {
        this.batch = batch;
        this.dryRun = dryRun;
    }

    FamilyCounts family(String code) {
        return families.computeIfAbsent(code, k -> new FamilyCounts());
    }

    void countMarked(String family, int level, boolean changed, boolean overMax) {
        FamilyCounts c = family(family);
        c.marked++;
        if (level >= 1) {
            c.required++;
        }
        if (changed) {
            c.changed++;
        } else {
            c.unchanged++;
        }
        if (overMax) {
            c.overMaxDod++;
        }
    }

    void subRowRead() { subRowsRead++; }
    void warn(String msg) { warnings.add(msg); }
    void error(String msg) { errors.add(msg); }

    public String getBatch() { return batch; }
    public boolean isDryRun() { return dryRun; }
    public Map<String, FamilyCounts> getFamilies() { return families; }
    public List<String> getWarnings() { return warnings; }
    public List<String> getErrors() { return errors; }
    public int getSubRowsRead() { return subRowsRead; }
    public boolean isFatal() { return subRowsRead == 0 || families.isEmpty() && !errors.isEmpty(); }

    public int getTotalChanged() {
        return families.values().stream().mapToInt(FamilyCounts::getChanged).sum();
    }

    public int getTotalMarked() {
        return families.values().stream().mapToInt(FamilyCounts::getMarked).sum();
    }
}
