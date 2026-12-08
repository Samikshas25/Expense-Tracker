import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Thread-safe expense storage persisted to a JSON file. Amounts are held as integer paise. */
final class ExpenseStore {
    record Expense(long id, String title, long paise, String category, String date) {
        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("title", title);
            m.put("amount", fmt(paise));
            m.put("category", category);
            m.put("date", date);
            return m;
        }
    }

    static String fmt(long paise) {
        return (paise / 100) + "." + String.format("%02d", paise % 100);
    }

    private final Path file;
    private final List<Expense> items = new ArrayList<>();
    private long nextId = 1;

    ExpenseStore(Path file) throws IOException {
        this.file = file;
        if (!Files.exists(file)) return;
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) Json.parse(Files.readString(file, StandardCharsets.UTF_8));
        nextId = ((BigDecimal) root.get("nextId")).longValueExact();
        for (Object o : (List<?>) root.get("expenses")) {
            Map<?, ?> m = (Map<?, ?>) o;
            items.add(new Expense(
                    ((BigDecimal) m.get("id")).longValueExact(),
                    (String) m.get("title"),
                    new BigDecimal((String) m.get("amount")).movePointRight(2).longValueExact(),
                    (String) m.get("category"),
                    (String) m.get("date")));
        }
    }

    private void save() throws IOException {
        List<Object> list = new ArrayList<>();
        for (Expense e : items) list.add(e.toMap());
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("nextId", nextId);
        root.put("expenses", list);
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, Json.write(root), StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    synchronized Expense add(String title, long paise, String category, String date) throws IOException {
        Expense e = new Expense(nextId++, title, paise, category, date);
        items.add(e);
        try {
            save();
        } catch (IOException ex) {
            items.remove(e);
            nextId--;
            throw ex;
        }
        return e;
    }

    synchronized boolean delete(long id) throws IOException {
        Expense found = null;
        for (Expense e : items) if (e.id() == id) found = e;
        if (found == null) return false;
        items.remove(found);
        try {
            save();
        } catch (IOException ex) {
            items.add(found);
            throw ex;
        }
        return true;
    }

    /** category "All" or null returns everything; newest date first. */
    synchronized List<Expense> list(String category) {
        List<Expense> out = new ArrayList<>();
        for (Expense e : items) if (category == null || category.equals("All") || e.category().equals(category)) out.add(e);
        out.sort(Comparator.comparing(Expense::date).thenComparingLong(Expense::id).reversed());
        return out;
    }
}
