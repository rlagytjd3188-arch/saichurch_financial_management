package org.church.steward.infrastructure.spreadsheet;

import java.time.LocalDate;
import java.util.*;

/** 은행 거래 파일을 표준 가져오기 열로 변환한다. */
public final class BankStatementNormalizer {
    public static final String CONTACT = "통장거래(미분류)";

    private BankStatementNormalizer() {
    }

    public static boolean supports(SpreadsheetData data) {
        return header(data) >= 0;
    }

    private static String text(Object v) {
        return v == null ? "" : v.toString().strip();
    }

    private static int header(SpreadsheetData data) {
        for (int i = 0; i < Math.min(40, data.rows().size()); i++) {
            var names = data.rows().get(i).stream().map(BankStatementNormalizer::text).map(s -> s.replace(" ", ""))
                    .toList();
            if (names.contains("거래일시") && (names.containsAll(List.of("거래금액", "구분", "거래후잔액"))
                    || names.containsAll(List.of("입금액", "출금액", "적요", "내용", "잔액"))))
                return i;
        }
        return -1;
    }

    public static SpreadsheetData normalize(SpreadsheetData data) {
        int header = header(data);
        if (header < 0)
            return data;
        Map<String, Integer> columns = new HashMap<>();
        var heads = data.rows().get(header);
        for (int i = 0; i < heads.size(); i++)
            columns.put(text(heads.get(i)).replace(" ", ""), i);
        if (columns.containsKey("입금액") && columns.containsKey("출금액")) {
            return normalizeSplitAmounts(data, header, columns);
        }
        List<List<Object>> rows = new ArrayList<>();
        rows.add(List.of("일자", "구분", "금액", "예산", "내용", "관계자", "비고"));
        for (var source : data.rows().subList(header + 1, data.rows().size())) {
            var get = new java.util.function.Function<String, String>() {
                public String apply(String key) {
                    var i = columns.get(key);
                    return i == null || i >= source.size() ? "" : text(source.get(i));
                }
            };
            String rawDate = get.apply("거래일시"), kind = get.apply("구분"), rawAmount = get.apply("거래금액");
            if (kind.isBlank() && rawAmount.isBlank())
                continue;
            Object amount = rawAmount;
            try {
                var n = new java.math.BigInteger(rawAmount.replace(",", "").replace("원", "").strip());
                amount = (kind.equals("출금") ? n.abs() : n).longValueExact();
            } catch (RuntimeException ignored) {
            }
            String details = get.apply("내용");
            String memo = "일시: " + rawDate + " / 거래: " + get.apply("거래구분") + " / 잔액: " + get.apply("거래후잔액") + " / 메모: "
                    + get.apply("메모");
            String budget = kind.equals("입금") ? offeringBudget(details, get.apply("메모")) : "";
            rows.add(List.of(date(rawDate), kind, amount, budget, description(rawDate, details), details, memo));
        }
        return new SpreadsheetData(rows, data.charset());
    }

    private static SpreadsheetData normalizeSplitAmounts(SpreadsheetData data, int header, Map<String, Integer> columns) {
        List<Integer> memoColumns = new ArrayList<>();
        var heads = data.rows().get(header);
        for (int i = 0; i < heads.size(); i++) {
            if (text(heads.get(i)).equals("메모")) {
                memoColumns.add(i);
            }
        }

        List<List<Object>> rows = new ArrayList<>();
        rows.add(List.of("일자", "입금액", "출금액", "예산", "내용", "관계자", "비고"));
        for (var source : data.rows().subList(header + 1, data.rows().size())) {
            String rawDate = text(cell(source, columns.get("거래일시")));
            Object income = cell(source, columns.get("입금액"));
            Object expense = cell(source, columns.get("출금액"));
            if (rawDate.equals("합계") || (emptyAmount(income) && emptyAmount(expense))) {
                continue;
            }
            String details = text(cell(source, columns.get("내용")));
            String memos = memoColumns.stream().map(index -> text(cell(source, index)))
                    .filter(memo -> !memo.isEmpty()).distinct().collect(java.util.stream.Collectors.joining(" / "));
            String remarks = "일시: " + rawDate + " / 적요: " + text(cell(source, columns.get("적요")))
                    + " / 잔액: " + text(cell(source, columns.get("잔액")));
            if (!memos.isEmpty()) {
                remarks += " / 메모: " + memos;
            }
            String budget = emptyAmount(expense) ? offeringBudget(details, memos) : "";
            rows.add(List.of(date(rawDate), income, expense, budget, description(rawDate, details), details, remarks));
        }
        return new SpreadsheetData(rows, data.charset());
    }

    private static Object cell(List<Object> row, int index) {
        return index < row.size() && row.get(index) != null ? row.get(index) : "";
    }

    private static boolean emptyAmount(Object amount) {
        return text(amount).isEmpty() || (amount instanceof Number number && number.doubleValue() == 0)
                || text(amount).matches("[+-]?0+(\\.0+)?");
    }

    private static Object date(String rawDate) {
        if (rawDate.length() >= 10) {
            try {
                return LocalDate.parse(rawDate.substring(0, 10).replace('.', '-').replace('/', '-'));
            } catch (java.time.format.DateTimeParseException ignored) {
            }
        }
        return rawDate;
    }

    private static String description(String rawDate, String details) {
        String time = rawDate.length() > 10 ? rawDate.substring(10).strip() : "";
        return time.isBlank() ? details : time + " · " + details;
    }

    private static String offeringBudget(String details, String memo) {
        String words = details + " " + memo;
        var types = new ArrayList<String>();
        for (String label : List.of("약정", "선교", "주정", "감사")) {
            if (words.contains(label)) {
                types.add(label + "헌금");
            }
        }
        for (String label : List.of("절기헌금", "특별헌금", "기타헌금")) {
            if (words.contains(label)) {
                types.add(label);
            }
        }
        return types.size() == 1 ? types.getFirst() : "";
    }
}
