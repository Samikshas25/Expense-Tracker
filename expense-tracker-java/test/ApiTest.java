import com.sun.net.httpserver.HttpServer;

import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Dependency-free tests. Run from project root: java -cp out ApiTest. Exit code 1 on failure. */
public class ApiTest {
    static int failures = 0;
    static HttpServer server;
    static String base;
    static final HttpClient http = HttpClient.newHttpClient();
    static Path data;

    static void start() throws Exception {
        server = ExpenseServer.create(0, data, Path.of("static/index.html"));
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    static void stop() { server.stop(0); }

    static HttpResponse<String> call(String method, String path, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
        if (body == null) b.method(method, HttpRequest.BodyPublishers.noBody());
        else b.method(method, HttpRequest.BodyPublishers.ofString(body)).header("Content-Type", "application/json");
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpResponse<String> add(String title, String amountJson, String cat, String date) throws Exception {
        return call("POST", "/api/expenses", String.format(
                "{\"title\":\"%s\",\"amount\":%s,\"category\":\"%s\",\"date\":\"%s\"}", title, amountJson, cat, date));
    }

    static String total(String cat) throws Exception {
        String body = call("GET", "/api/expenses?category=" + cat, null).body();
        Matcher m = Pattern.compile("\"total\":\"([^\"]+)\"").matcher(body);
        return m.find() ? m.group(1) : "?";
    }

    static String idOf(String json) {
        Matcher m = Pattern.compile("\"id\":(\\d+)").matcher(json);
        return m.find() ? m.group(1) : "?";
    }

    static void check(String name, Object expected, Object actual) {
        boolean ok = Objects.equals(expected, actual);
        if (!ok) failures++;
        System.out.println((ok ? "ok   " : "FAIL ") + name + (ok ? "" : "  expected=" + expected + " actual=" + actual));
    }

    static void freshData() throws Exception {
        data = Files.createTempDirectory("exp").resolve("expenses.json");
    }

    public static void main(String[] args) throws Exception {
        // 1. Acceptance checks
        freshData(); start();
        HttpResponse<String> r = add("Lunch", "\"100\"", "Food", "2026-12-08");
        check("add Lunch -> 201", 201, r.statusCode());
        String lunchId = idOf(r.body());
        add("Bus", "\"50\"", "Travel", "2026-12-08");
        add("Dinner", "\"150\"", "Food", "2026-12-08");
        check("All total", "300.00", total("All"));
        check("Food total", "250.00", total("Food"));
        check("delete Lunch -> 200", 200, call("DELETE", "/api/expenses/" + lunchId, null).statusCode());
        check("Food total after delete", "150.00", total("Food"));
        check("All total after delete", "200.00", total("All"));
        HttpResponse<String> bad = add("Bad", "\"-10\"", "Food", "2026-12-08");
        check("amount -10 -> 400", 400, bad.statusCode());
        check("amount -10 has error", true, bad.body().contains("\"error\""));
        check("total unchanged after rejected add", "200.00", total("All"));

        // 2. Persistence across restart (same data file)
        stop(); start();
        check("total after restart", "200.00", total("All"));
        stop();

        // 3. Validation
        freshData(); start();
        String[][] invalid = {
                {"", "\"10\"", "Food", "2026-12-08"}, {"   ", "\"10\"", "Food", "2026-12-08"},
                {"x", "\"0\"", "Food", "2026-12-08"}, {"x", "\"-10\"", "Food", "2026-12-08"}, {"x", "-10", "Food", "2026-12-08"},
                {"x", "\"abc\"", "Food", "2026-12-08"}, {"x", "\"10.123\"", "Food", "2026-12-08"}, {"x", "10.123", "Food", "2026-12-08"},
                {"x", "\"\"", "Food", "2026-12-08"}, {"x", "null", "Food", "2026-12-08"}, {"x", "\"NaN\"", "Food", "2026-12-08"},
                {"x", "\"99999999\"", "Food", "2026-12-08"},
                {"x", "\"10\"", "Rent", "2026-12-08"}, {"x", "\"10\"", "Food", ""},
                {"x", "\"10\"", "Food", "2026-02-30"}, {"x", "\"10\"", "Food", "08-12-2026"}};
        for (String[] c : invalid)
            check("reject " + Arrays.toString(c), 400, add(c[0], c[1], c[2], c[3]).statusCode());
        check("malformed JSON -> 400", 400, call("POST", "/api/expenses", "{bad").statusCode());
        check("bad filter -> 400", 400, call("GET", "/api/expenses?category=Rent", null).statusCode());
        check("nothing stored by invalid input", "0.00", total("All"));

        // 4. Decimals, unique ids, 404
        String a = add("A", "\"0.10\"", "Other", "2026-12-08").body();
        String b = add("B", "0.20", "Other", "2026-12-08").body();   // JSON number literal
        check("number literal accepted", true, b.contains("\"amount\":\"0.20\""));
        check("ids unique", false, idOf(a).equals(idOf(b)));
        check("decimal total exact", "0.30", total("All"));
        check("delete unknown id -> 404", 404, call("DELETE", "/api/expenses/9999", null).statusCode());
        check("GET / serves page", 200, call("GET", "/", null).statusCode());
        stop();

        System.out.println(failures == 0 ? "\nALL PASSED" : "\n" + failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
