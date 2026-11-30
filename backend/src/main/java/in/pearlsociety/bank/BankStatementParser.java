package in.pearlsociety.bank;

import in.pearlsociety.ai.BankPdfAssistiveExtractor;
import in.pearlsociety.ai.BankPdfAssistiveExtractor.AmbiguousLine;
import in.pearlsociety.ai.BankPdfAssistiveExtractor.AssistiveOutcome;
import in.pearlsociety.ai.BankPdfAssistiveExtractor.AssistiveRow;
import in.pearlsociety.payment.UtrNormalizer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses CSV and text-based PDF bank statements into clearly identified incoming credit transactions.
 * Uses deterministic parsing first; for ambiguous/unstructured PDF lines, optionally invokes
 * {@link BankPdfAssistiveExtractor} with strict validation. Debits are skipped; uncertain rows are flagged.
 */
@Component
public class BankStatementParser {

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy"),
            new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("dd MMM yyyy").toFormatter(Locale.ENGLISH),
            new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("dd-MMM-yyyy").toFormatter(Locale.ENGLISH)
    );

    private static final Pattern PDF_DATE_PATTERN = Pattern.compile("\\b(\\d{4}-\\d{2}-\\d{2}|\\d{2}[/-]\\d{2}[/-]\\d{4}|\\d{2}[\\s-][A-Za-z]{3}[\\s-]\\d{4})\\b");
    private static final Pattern PDF_UTR_PATTERN = Pattern.compile("\\b(TXN[0-9A-Z]{6,24}|[0-9]{12,18}|(?:UPI|NEFT|RTGS|IMPS)[A-Z0-9]{6,22})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern PDF_AMOUNT_PATTERN = Pattern.compile("(?:₹|Rs\\.?|INR)?\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]{1,2})|[0-9]+\\.[0-9]{2})\\b", Pattern.CASE_INSENSITIVE);

    private final BankPdfAssistiveExtractor assistiveExtractor;

    public BankStatementParser() {
        this(null);
    }

    @Autowired
    public BankStatementParser(BankPdfAssistiveExtractor assistiveExtractor) {
        this.assistiveExtractor = assistiveExtractor;
    }

    public record ParsedBankRow(
            String rawUtr,
            String normalizedUtr,
            BigDecimal amount,
            LocalDate transactionDate,
            String payerName,
            String rawNarration,
            int sourceLineNumber,
            Integer sourcePageNumber,
            String parseSource,
            String rawRowText,
            String geminiModel,
            BigDecimal extractionConfidence) {
        public ParsedBankRow(
                String rawUtr,
                String normalizedUtr,
                BigDecimal amount,
                LocalDate transactionDate,
                String payerName,
                String rawNarration,
                int sourceLineNumber,
                String parseSource,
                String rawRowText,
                String geminiModel) {
            this(rawUtr, normalizedUtr, amount, transactionDate, payerName, rawNarration,
                    sourceLineNumber, null, parseSource, rawRowText, geminiModel, null);
        }
    }

    public record ParsedStatement(
            List<ParsedBankRow> rows,
            List<String> warnings,
            int totalRowsParsed,
            int rowsFailed,
            boolean unreadablePdf,
            String parserMode,
            String geminiModel) {
        public ParsedStatement(List<ParsedBankRow> rows, List<String> warnings, int totalRowsParsed, int rowsFailed, boolean unreadablePdf) {
            this(rows, warnings, totalRowsParsed, rowsFailed, unreadablePdf, "deterministic_csv", null);
        }
    }

    public ParsedStatement parse(byte[] bytes, String sourceType) {
        if ("csv".equals(sourceType)) {
            return parseCsv(bytes);
        }
        if ("pdf".equals(sourceType)) {
            return parsePdf(bytes);
        }
        throw new IllegalArgumentException("Unsupported sourceType: " + sourceType);
    }

    ParsedStatement parseCsv(byte[] bytes) {
        List<ParsedBankRow> rows = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int totalRows = 0;
        int failed = 0;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null || headerLine.isBlank()) {
                return new ParsedStatement(rows, List.of("CSV file has no header row"), 0, 0, false, "deterministic_csv", null);
            }
            if (!headerLine.isEmpty() && headerLine.charAt(0) == '\uFEFF') {
                headerLine = headerLine.substring(1);
            }
            List<String> headers = splitCsvLine(headerLine);
            Map<String, Integer> colIndex = new HashMap<>();
            for (int i = 0; i < headers.size(); i++) {
                colIndex.put(headers.get(i).trim().toLowerCase(Locale.ROOT), i);
            }

            int utrCol = findCol(colIndex, "utr", "reference no", "ref no", "txn id", "transaction id", "cheque/ref no", "utr no");
            int creditCol = findCol(colIndex, "credit", "deposit", "credit (inr)", "deposit amt", "cr");
            int debitCol = findCol(colIndex, "debit", "withdrawal", "debit (inr)", "dr");
            int amountCol = findCol(colIndex, "amount", "txn amount");
            int typeCol = findCol(colIndex, "type", "dr/cr", "txn type");
            int dateCol = findCol(colIndex, "date", "transaction date", "value date", "post date", "txn date");
            int payerCol = findCol(colIndex, "payer name", "payer");
            int narrationCol = findCol(colIndex, "narration", "description", "particulars", "remarks");

            if (utrCol < 0 || dateCol < 0 || (creditCol < 0 && amountCol < 0)) {
                return new ParsedStatement(rows, List.of("CSV missing required columns (UTR, Date, and Credit/Amount)"),
                        0, 1, false, "deterministic_csv", null);
            }

            String line;
            int lineNum = 1;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (line.isBlank()) continue;
                totalRows++;
                List<String> cols = splitCsvLine(line);

                String rawUtr = getCol(cols, utrCol);
                String rawDate = getCol(cols, dateCol);
                String payer = getCol(cols, payerCol);
                String narration = getCol(cols, narrationCol);

                BigDecimal debitAmt = parsePositiveAmountOrNull(getCol(cols, debitCol));
                BigDecimal creditAmt = creditCol >= 0
                        ? parsePositiveAmountOrNull(getCol(cols, creditCol))
                        : null;

                if (creditCol >= 0 && debitCol >= 0 && debitAmt != null && creditAmt != null) {
                    failed++;
                    warnings.add("Row " + lineNum + ": ambiguous row has both credit and debit amounts; skipped");
                    continue;
                }
                if (debitAmt != null && creditAmt == null) {
                    continue; // Debit row skipped
                }

                BigDecimal amount = creditAmt;
                if (amount == null && amountCol >= 0) {
                    String typeVal = getCol(cols, typeCol).toUpperCase(Locale.ROOT);
                    if (typeVal.equals("DR") || typeVal.equals("DEBIT")) {
                        continue;
                    }
                    String rawAmt = getCol(cols, amountCol);
                    if (rawAmt.startsWith("-")) {
                        continue;
                    }
                    amount = parsePositiveAmountOrNull(rawAmt);
                }

                if (amount == null) {
                    if (creditCol >= 0 && getCol(cols, creditCol).isBlank()) {
                        continue;
                    }
                    failed++;
                    warnings.add("Row " + lineNum + ": missing or invalid credit amount");
                    continue;
                }

                String normalizedUtr = UtrNormalizer.normalize(rawUtr);
                if (!UtrNormalizer.isValidLength(normalizedUtr)) {
                    failed++;
                    warnings.add("Row " + lineNum + ": missing or invalid UTR '" + rawUtr + "'");
                    continue;
                }

                LocalDate txDate = parseDate(rawDate);
                if (txDate == null) {
                    failed++;
                    warnings.add("Row " + lineNum + ": unparseable date '" + rawDate + "'");
                    continue;
                }

                String effectivePayer = payer.isBlank() ? truncate(narration, 255) : truncate(payer, 255);
                rows.add(new ParsedBankRow(rawUtr.trim(), normalizedUtr, amount, txDate,
                        effectivePayer.isBlank() ? null : effectivePayer,
                        narration.isBlank() ? null : narration,
                        lineNum, "deterministic", truncate(line, 500), null));
            }
        } catch (Exception e) {
            warnings.add("CSV parse error: " + e.getMessage());
            failed++;
        }

        return new ParsedStatement(rows, warnings, totalRows, failed, false, "deterministic_csv", null);
    }

    ParsedStatement parsePdf(byte[] bytes) {
        List<ParsedBankRow> rows = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<AmbiguousLine> ambiguousLines = new ArrayList<>();
        int totalRows = 0;
        int failed = 0;
        boolean hasExtractableText = false;

        try (PDDocument doc = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            int pageCount = Math.max(1, doc.getNumberOfPages());
            int globalLineNumber = 0;

            for (int page = 1; page <= pageCount; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = stripper.getText(doc);
                if (text == null || text.replaceAll("\\s+", "").isEmpty()) {
                    continue;
                }
                if (text.replaceAll("\\s+", "").length() >= 20) {
                    hasExtractableText = true;
                }

                String[] lines = text.split("\\r?\\n");
                for (String rawLine : lines) {
                    globalLineNumber++;
                    String line = rawLine.trim();
                    if (line.isEmpty()) continue;

                    String upper = line.toUpperCase(Locale.ROOT);
                    if (upper.contains("OPENING BALANCE") || upper.contains("CLOSING BALANCE")
                            || upper.contains("STATEMENT OF ACCOUNT")) {
                        continue;
                    }

                    Matcher dateMatcher = PDF_DATE_PATTERN.matcher(line);
                    if (!dateMatcher.find()) {
                        continue;
                    }
                    totalRows++;

                    if (upper.contains(" DR ") || upper.endsWith(" DR") || upper.contains("DEBIT") || upper.contains("WDL")) {
                        continue; // Skip debits
                    }

                    LocalDate txDate = parseDate(dateMatcher.group(1));
                    Matcher utrMatcher = PDF_UTR_PATTERN.matcher(line);
                    Matcher amtMatcher = PDF_AMOUNT_PATTERN.matcher(line);

                    String rawUtr = null;
                    String normalizedUtr = null;
                    boolean multipleDistinctUtrs = false;
                    while (utrMatcher.find()) {
                        String candidateRaw = utrMatcher.group(1);
                        String candidateNorm = UtrNormalizer.normalize(candidateRaw);
                        if (UtrNormalizer.isValidLength(candidateNorm)) {
                            if (normalizedUtr == null) {
                                rawUtr = candidateRaw;
                                normalizedUtr = candidateNorm;
                            } else if (!normalizedUtr.equals(candidateNorm)) {
                                multipleDistinctUtrs = true;
                                break;
                            }
                        }
                    }

                    BigDecimal amount = null;
                    while (amtMatcher.find()) {
                        BigDecimal candidate = parsePositiveAmountOrNull(amtMatcher.group(1));
                        if (candidate != null) {
                            amount = candidate;
                        }
                    }

                    if (multipleDistinctUtrs || txDate == null || !UtrNormalizer.isValidLength(normalizedUtr) || amount == null) {
                        if (ambiguousLines.size() < 50) {
                            ambiguousLines.add(new AmbiguousLine(globalLineNumber, truncate(line, 500), page));
                        } else {
                            failed++;
                            warnings.add("PDF line " + globalLineNumber + " (page " + page + "): ambiguous credit row (exceeded assistive parse cap)");
                        }
                        continue;
                    }

                    rows.add(new ParsedBankRow(rawUtr.trim(), normalizedUtr, amount, txDate, null,
                            truncate(line, 500), globalLineNumber, page, "deterministic",
                            truncate(line, 500), null, new BigDecimal("1.000")));
                }
            }

            if (!hasExtractableText) {
                return new ParsedStatement(rows, List.of("PDF contains no extractable text (likely scanned/image-based); manual review required"),
                        0, 0, true, "deterministic_pdf", null);
            }
        } catch (Exception e) {
            return new ParsedStatement(rows, List.of("Unable to read PDF: " + e.getMessage()),
                    0, 0, true, "deterministic_pdf", null);
        }

        String parserMode = "deterministic_pdf";
        String geminiModel = null;
        if (!ambiguousLines.isEmpty()) {
            if (assistiveExtractor != null && assistiveExtractor.isConfigured()) {
                AssistiveOutcome outcome = assistiveExtractor.parseAmbiguousLines(ambiguousLines);
                if (outcome.invoked()) {
                    parserMode = "deterministic_pdf_plus_gemini";
                    geminiModel = outcome.modelUsed();
                }
                for (AssistiveRow ar : outcome.acceptedCredits()) {
                    rows.add(new ParsedBankRow(
                            ar.rawUtr(), ar.normalizedUtr(), ar.amount(), ar.transactionDate(),
                            ar.payerName(), ar.narration(), ar.lineNumber(), ar.pageNumber(),
                            "gemini_assistive", ar.rawText(), geminiModel,
                            BigDecimal.valueOf(ar.confidence())));
                }
                warnings.addAll(outcome.warnings());
                int resolvedCount = outcome.acceptedCredits().size();
                failed += Math.max(0, ambiguousLines.size() - resolvedCount);
            } else {
                for (AmbiguousLine al : ambiguousLines) {
                    failed++;
                    warnings.add("PDF line " + al.lineNumber() + ": ambiguous credit row (missing clear date, UTR, or decimal amount)");
                }
            }
        }

        return new ParsedStatement(rows, warnings, totalRows, failed, false, parserMode, geminiModel);
    }

    private static int findCol(Map<String, Integer> colIndex, String... aliases) {
        for (String alias : aliases) {
            Integer idx = colIndex.get(alias);
            if (idx != null) return idx;
        }
        return -1;
    }

    private static String getCol(List<String> cols, int idx) {
        return (idx >= 0 && idx < cols.size()) ? cols.get(idx).trim() : "";
    }

    private static BigDecimal parsePositiveAmountOrNull(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String cleaned = raw.replaceAll("[^0-9.-]", "").trim();
        if (cleaned.isEmpty()) return null;
        try {
            BigDecimal val = new BigDecimal(cleaned);
            return val.compareTo(BigDecimal.ZERO) > 0 ? val : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        for (DateTimeFormatter fmt : DATE_FORMATS) {
            try {
                return LocalDate.parse(trimmed, fmt);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static List<String> splitCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (c == ',' && !inQuotes) {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        fields.add(current.toString());
        return fields;
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
