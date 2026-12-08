import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

/** Expense Tracker backend using only the JDK. */
public class ExpenseServer {
    static final Set<String> CATEGORIES = new LinkedHashSet<>(List.of("Food", "Travel", "Other"));
    static final BigDecimal MAX_AMOUNT = new BigDecimal("10000000");
    static final Pattern AMOUNT_RE = Pattern.compile("^\\d+(\\.\\d{1,2})?$");
    static final Pattern DATE_RE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    static final Pattern DELETE_RE = Pattern.compile("^/api/expenses/(\\d+)$");

    record Parsed(String title, long paise, String category, String date, String error) {
        static Parsed fail(String msg) { return new Parsed(null, 0, null, null, msg); }
    }

    static Parsed validate(Object body) {
        if (!(body instanceof Map)) return Parsed.fail("Request body must be a JSON object.");
        Map<?, ?> d = (Map<?, ?>) body;

        Object t = d.get("title");
        if (!(t instanceof String) || ((String) t).isBlank()) return Parsed.fail("Title is required.");
        String title = ((String) t).strip();
        if (title.length() > 100) return Parsed.fail("Title must be 100 characters or fewer.");

        String amountMsg = "Amount must be a positive number with at most 2 decimal places (max 10000000).";
        BigDecimal amount;
        Object a = d.get("amount");
        try {
            if (a instanceof String) {
                String s = ((String) a).strip();
                if (!AMOUNT_RE.matcher(s).matches()) return Parsed.fail(amountMsg);
                amount = new BigDecimal(s);
            } else if (a instanceof BigDecimal) {
                amount = (BigDecimal) a;
            } else {
                return Parsed.fail(amountMsg);
            }
            if (amount.signum() <= 0 || amount.compareTo(MAX_AMOUNT) > 0
                    || amount.stripTrailingZeros().scale() > 2) return Parsed.fail(amountMsg);
        } catch (NumberFormatException | ArithmeticException e) {
            return Parsed.fail(amountMsg);
        }

        Object c = d.get("category");
        if (!(c instanceof String) || !CATEGORIES.contains(c))
            return Parsed.fail("Category must be one of: " + String.join(", ", CATEGORIES) + ".");

        Object dt = d.get("date");
        if (!(dt instanceof String) || !DATE_RE.matcher((String) dt).matches())
            return Parsed.fail("Date is required in YYYY-MM-DD format.");
        try {
            LocalDate.parse((String) dt, DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (java.time.DateTimeException e) {
            return Parsed.fail("Date is not a real calendar date.");
        }

        return new Parsed(title, amount.movePointRight(2).longValueExact(), (String) c, (String) dt, null);
    }

    static HttpServer create(int port, Path dataFile, Path indexHtml) throws IOException {
        ExpenseStore store = new ExpenseStore(dataFile);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", ex -> {
            try {
                route(ex, store, indexHtml);
            } catch (Exception e) {
                send(ex, 500, "application/json", Json.write(Map.of("error", "Internal server error.")));
            } finally {
                ex.close();
            }
        });
        return server;
    }

    static void route(HttpExchange ex, ExpenseStore store, Path indexHtml) throws IOException {
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();

        if (method.equals("GET") && path.equals("/")) {
            send(ex, 200, "text/html; charset=utf-8", Files.readString(indexHtml, StandardCharsets.UTF_8));
        } else if (method.equals("GET") && path.equals("/api/expenses")) {
            String cat = queryParam(ex.getRequestURI().getRawQuery(), "category");
            if (cat == null) cat = "All";
            if (!cat.equals("All") && !CATEGORIES.contains(cat)) {
                send(ex, 400, "application/json", Json.write(Map.of("error", "Invalid category filter.")));
                return;
            }
            List<ExpenseStore.Expense> rows = store.list(cat);
            long total = 0;
            List<Object> out = new ArrayList<>();
            for (ExpenseStore.Expense e : rows) { total += e.paise(); out.add(e.toMap()); }
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("expenses", out);
            res.put("total", ExpenseStore.fmt(total));
            send(ex, 200, "application/json", Json.write(res));
        } else if (method.equals("POST") && path.equals("/api/expenses")) {
            Object body;
            try {
                byte[] raw = ex.getRequestBody().readNBytes(20_000);
                body = Json.parse(new String(raw, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                send(ex, 400, "application/json", Json.write(Map.of("error", "Invalid JSON.")));
                return;
            }
            Parsed p = validate(body);
            if (p.error() != null) {
                send(ex, 400, "application/json", Json.write(Map.of("error", p.error())));
                return;
            }
            ExpenseStore.Expense e = store.add(p.title(), p.paise(), p.category(), p.date());
            send(ex, 201, "application/json", Json.write(e.toMap()));
        } else if (method.equals("DELETE") && DELETE_RE.matcher(path).matches()) {
            var m = DELETE_RE.matcher(path);
            m.matches();
            long id;
            try { id = Long.parseLong(m.group(1)); } catch (NumberFormatException e) { id = -1; }
            if (id < 0 || !store.delete(id)) {
                send(ex, 404, "application/json", Json.write(Map.of("error", "Expense not found.")));
            } else {
                send(ex, 200, "application/json", Json.write(Map.of("deleted", id)));
            }
        } else {
            send(ex, 404, "application/json", Json.write(Map.of("error", "Not found.")));
        }
    }

    static String queryParam(String rawQuery, String name) {
        if (rawQuery == null) return null;
        for (String pair : rawQuery.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv[0].equals(name)) return kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "";
        }
        return null;
    }

    static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
    }

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8000"));
        Path data = Path.of(System.getenv().getOrDefault("EXPENSE_DATA", "expenses.json"));
        Path index = Path.of(System.getenv().getOrDefault("EXPENSE_INDEX", "static/index.html"));
        create(port, data, index).start();
        System.out.println("Expense Tracker running at http://127.0.0.1:" + port + "  (data: " + data.toAbsolutePath() + ")");
    }
}
