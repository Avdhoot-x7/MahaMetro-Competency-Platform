package in.mahametro.competency.employees;

import java.util.List;
import java.util.TreeSet;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** The list of departments: the ones the super admin added plus any already used on a staff record, A to Z. */
@Service
public class DepartmentDirectory {

    private final JdbcTemplate jdbc;

    public DepartmentDirectory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<String> names() {
        TreeSet<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        try {
            out.addAll(jdbc.queryForList("SELECT name FROM department", String.class));
        } catch (Exception ignored) {
            // older databases without the department table still list departments from staff records
        }
        for (String d : jdbc.queryForList("SELECT DISTINCT department FROM employee WHERE department IS NOT NULL", String.class)) {
            if (d != null && !d.isBlank()) out.add(d.trim());
        }
        out.removeIf(s -> s == null || s.isBlank());
        return List.copyOf(out);
    }
}
