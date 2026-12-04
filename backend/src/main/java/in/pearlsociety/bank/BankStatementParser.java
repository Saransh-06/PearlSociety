package in.pearlsociety.bank;

import in.pearlsociety.ai.BankPdfAssistiveExtractor;
import in.pearlsociety.ai.BankPdfAssistiveExtractor.AmbiguousLine;
import in.pearlsociety.ai.BankPdfAssistiveExtractor.AssistiveOutcome;
import in.pearlsociety.ai.BankPdfAssistiveExtractor.AssistiveRow;
import in.pearlsociety.ai.BankStatementVisionExtractor;
import in.pearlsociety.ai.BankStatementVisionExtractor.VisionOutcome;
import in.pearlsociety.ai.BankStatementVisionExtractor.VisionRow;
import in.pearlsociety.payment.UtrNormalizer;
import in.pearlsociety.storage.FileSniffer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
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
            new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("dd-MMM-yyyy").toFormatter(Locale.ENGLISH),
            new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("dd MMM, yyyy").toFormatter(Locale.ENGLISH),
            new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("MMM dd, yyyy").toFormatter(Locale.ENGLISH)
    );

    private static final Pattern PDF_DATE_PATTERN = Pattern.compile("\\b(\\d{4}-\\d{2}-\\d{2}|\\d{2}[/-]\\d{2}[/-]\\d{4}|\\d{2}[\\s-][A-Za-z]{3}[\\s-]\\d{4}|\\d{1,2}\\s+[A-Za-z]{3},?\\s+\\d{4}|[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4})\\b");
    private static final Pattern PDF_UTR_PATTERN = Pattern.compile("\\b(TXN[0-9A-Z]{6,24}|[0-9]{12,18}|(?:UPI|NEFT|RTGS|IMPS|T)[A-Z0-9]{6,24})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RECEIPT_LABELED_UTR_PATTERN = Pattern.compile("(?i)(?:UTR|UPI\\s*Ref(?:erence)?(?:\\s*No\\.?)?|Transaction\\s*ID|Txn\\s*ID|Ref(?:erence)?\\s*No\\.?)\\s*[:#-]?\\s*([A-Z0-9-]{6,32})");
    private static final Pattern PDF_AMOUNT_PATTERN = Pattern.compile("(?:₹|Rs\\.?|INR)?\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]{1,2})|[0-9]+\\.[0-9]{2})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RECEIPT_AMOUNT_PATTERN = Pattern.compile("(?:₹|Rs\\.?|INR)\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)\\b", Pattern.CASE_INSENSITIVE);

    public static final int MAX_PDF_PAGES = 25;

    private final BankPdfAssistiveExtractor assistiveExtractor;
    private final BankStatementVisionExtractor visionExtractor;

    public BankStatementParser() {
        this(null, null);
    }

    public BankStatementParser(BankPdfAssistiveExtractor assistiveExtractor) {
        this(assistiveExtractor, null);
    }

    @Autowired
    public BankStatementParser(
            BankPdfAssistiveExtractor assistiveExtractor,
            BankStatementVisionExtractor visionExtractor) {
        this.assistiveExtractor = assistiveExtractor;
        this.visionExtractor = visionExtractor;
    }

    public record ParsedBankRow(
            String rawUtr,
            String normalizedUtr,
            BigDecimal amount,
            String currency,
            LocalDate transactionDate,
            String payerName,
            String rawNarration,
            String paymentApp,
            String direction,
            String recordType,
            String extractionStatus,
            List<String> missingFields,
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
                String currency,
                LocalDate transactionDate,
                String payerName,
                String rawNarration,
                int sourceLineNumber,
                Integer sourcePageNumber,
                String parseSource,
                String rawRowText,
                String geminiModel,
                BigDecimal extractionConfidence) {
            this(rawUtr, normalizedUtr, amount, currency, transactionDate, payerName, rawNarration,
                    null, "credit", "statement_row", "extracted", List.of(),
                    sourceLineNumber, sourcePageNumber, parseSource, rawRowText, geminiModel, extractionConfidence);
        }

        public ParsedBankRow(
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
            this(rawUtr, normalizedUtr, amount, "INR", transactionDate, payerName, rawNarration,
                    sourceLineNumber, sourcePageNumber, parseSource, rawRowText, geminiModel, extractionConfidence);
        }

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
            this(rawUtr, normalizedUtr, amount, "INR", transactionDate, payerName, rawNarration,
                    sourceLineNumber, null, parseSource, rawRowText, geminiModel, null);
        }
    }

    public record ParsedStatement(
            List<ParsedBankRow> rows,
            List<String> warnings,
            int totalRowsParsed,
            int rowsSkipped,
            int rowsFailed,
            boolean unreadablePdf,
            boolean aiUnavailable,
            boolean geminiCalled,
            String geminiStatus,
            String geminiErrorCategory,
            int geminiExtractedRows,
            String documentType,
            String parserMode,
            String geminiModel) {
        public ParsedStatement(List<ParsedBankRow> rows, List<String> warnings, int totalRowsParsed, int rowsSkipped, int rowsFailed, boolean unreadablePdf, boolean aiUnavailable, String documentType, String parserMode, String geminiModel) {
            this(rows, warnings, totalRowsParsed, rowsSkipped, rowsFailed, unreadablePdf, aiUnavailable,
                    false, "not_needed", null, 0, documentType, parserMode, geminiModel);
        }

        public ParsedStatement(List<ParsedBankRow> rows, List<String> warnings, int totalRowsParsed, int rowsSkipped, int rowsFailed, boolean unreadablePdf, boolean aiUnavailable, String parserMode, String geminiModel) {
            this(rows, warnings, totalRowsParsed, rowsSkipped, rowsFailed, unreadablePdf, aiUnavailable, "bank_statement", parserMode, geminiModel);
        }

        public ParsedStatement(List<ParsedBankRow> rows, List<String> warnings, int totalRowsParsed, int rowsFailed, boolean unreadablePdf, String parserMode, String geminiModel) {
            this(rows, warnings, totalRowsParsed, 0, rowsFailed, unreadablePdf, false, "bank_statement", parserMode, geminiModel);
        }

        public ParsedStatement(List<ParsedBankRow> rows, List<String> warnings, int totalRowsParsed, int rowsFailed, boolean unreadablePdf) {
            this(rows, warnings, totalRowsParsed, 0, rowsFailed, unreadablePdf, false, "bank_statement", "deterministic_csv", null);
        }
    }

    public ParsedStatement parse(byte[] bytes, String sourceType) {
        return switch (sourceType) {
            case "csv" -> parseCsv(bytes);
            case "xlsx" -> parseXlsx(bytes);
            case "pdf" -> parsePdf(bytes);
            case "png", "jpg", "webp" -> parseImageStatement(bytes, FileSniffer.mimeTypeForStatementSource(sourceType));
            default -> throw new IllegalArgumentException("Unsupported sourceType: " + sourceType);
        };
    }

    ParsedStatement parseXlsx(byte[] bytes) {
        List<List<String>> sheetRows = XlsxStatementReader.readFirstSheetRows(bytes);
        return parseTabularRows(sheetRows, "deterministic_xlsx");
    }

    ParsedStatement parseImageStatement(byte[] bytes, String mimeType) {
        if (visionExtractor == null) {
            return new ParsedStatement(List.of(),
                    List.of("AI statement extraction is not configured for image statements; upload CSV, XLSX, or text-based PDF."),
                    0, 0, 0, true, true, "vision_image", null);
        }
        VisionOutcome outcome = visionExtractor.extractStatement(bytes, mimeType);
        return toVisionParsedStatement(outcome, "gemini_vision_image");
    }

    ParsedStatement parseCsv(byte[] bytes) {
        List<List<String>> tableRows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null || headerLine.isBlank()) {
                return new ParsedStatement(List.of(), List.of("CSV file has no header row"), 0, 0, 0, false, false, "deterministic_csv", null);
            }
            if (!headerLine.isEmpty() && headerLine.charAt(0) == '\uFEFF') {
                headerLine = headerLine.substring(1);
            }
            char delimiter = detectDelimiter(headerLine);
            tableRows.add(splitDelimitedLine(headerLine, delimiter));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                tableRows.add(splitDelimitedLine(line, delimiter));
            }
        } catch (Exception e) {
            return new ParsedStatement(List.of(), List.of("CSV parse error: " + e.getMessage()), 0, 0, 1, false, false, "deterministic_csv", null);
        }
        return parseTabularRows(tableRows, "deterministic_csv");
    }

    private ParsedStatement parseTabularRows(List<List<String>> tableRows, String parserMode) {
        List<ParsedBankRow> rows = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int totalRows = 0;
        int skipped = 0;
        int failed = 0;

        if (tableRows == null || tableRows.isEmpty()) {
            return new ParsedStatement(rows, List.of("Statement file has no header row"), 0, 0, 0, false, false, parserMode, null);
        }

        List<String> headers = tableRows.getFirst();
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
        int currencyCol = findCol(colIndex, "currency", "ccy");

        if (utrCol < 0 || dateCol < 0 || (creditCol < 0 && amountCol < 0)) {
            return new ParsedStatement(rows, List.of("Statement missing required columns (UTR, Date, and Credit/Amount)"),
                    0, 0, 1, false, false, parserMode, null);
        }

        for (int i = 1; i < tableRows.size(); i++) {
            int lineNum = i + 1;
            List<String> cols = tableRows.get(i);
            if (cols.stream().allMatch(String::isBlank)) continue;
            totalRows++;

            String rawUtr = getCol(cols, utrCol);
            String rawDate = getCol(cols, dateCol);
            String payer = getCol(cols, payerCol);
            String narration = getCol(cols, narrationCol);
            String currency = currencyCol >= 0 ? getCol(cols, currencyCol).toUpperCase(Locale.ROOT) : "INR";
            if (currency.isBlank() || currency.length() > 10) currency = "INR";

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
                skipped++;
                continue; // Debit row skipped
            }

            BigDecimal amount = creditAmt;
            if (amount == null && amountCol >= 0) {
                String typeVal = getCol(cols, typeCol).toUpperCase(Locale.ROOT);
                if (typeVal.equals("DR") || typeVal.equals("DEBIT")) {
                    skipped++;
                    continue;
                }
                String rawAmt = getCol(cols, amountCol);
                if (rawAmt.startsWith("-")) {
                    skipped++;
                    continue;
                }
                amount = parsePositiveAmountOrNull(rawAmt);
            }

            if (amount == null) {
                if (creditCol >= 0 && getCol(cols, creditCol).isBlank()) {
                    skipped++;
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
            String rawLine = String.join(",", cols);
            rows.add(new ParsedBankRow(rawUtr.trim(), normalizedUtr, amount, currency, txDate,
                    effectivePayer.isBlank() ? null : effectivePayer,
                    narration.isBlank() ? null : narration,
                    lineNum, null, "deterministic", truncate(rawLine, 500), null, new BigDecimal("1.000")));
        }

        return new ParsedStatement(rows, warnings, totalRows, skipped, failed, false, false, parserMode, null);
    }

    ParsedStatement parsePdf(byte[] bytes) {
        List<ParsedBankRow> rows = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<AmbiguousLine> ambiguousLines = new ArrayList<>();
        int totalRows = 0;
        int skipped = 0;
        int failed = 0;
        boolean hasExtractableText = false;
        int pageCount = 1;
        boolean sawMultiUtrLine = false;
        StringBuilder fullPdfText = new StringBuilder();

        try (PDDocument doc = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            pageCount = Math.max(1, doc.getNumberOfPages());
            int pagesToRead = Math.min(pageCount, MAX_PDF_PAGES);
            if (pageCount > MAX_PDF_PAGES) {
                warnings.add("PDF has " + pageCount + " pages; processed first " + MAX_PDF_PAGES + " pages. Split larger statements or export CSV/XLSX.");
            }
            int globalLineNumber = 0;

            for (int page = 1; page <= pagesToRead; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = stripper.getText(doc);
                if (text == null || text.replaceAll("\\s+", "").isEmpty()) {
                    continue;
                }
                fullPdfText.append(text).append('\n');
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
                        skipped++;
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
                                sawMultiUtrLine = true;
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

                    rows.add(new ParsedBankRow(rawUtr.trim(), normalizedUtr, amount, "INR", txDate, null,
                            truncate(line, 500), globalLineNumber, page, "deterministic",
                            truncate(line, 500), null, new BigDecimal("1.000")));
                }
            }

            if (!hasExtractableText) {
                if (pageCount > MAX_PDF_PAGES) {
                    return new ParsedStatement(rows,
                            List.of("Scanned PDF has " + pageCount + " pages (max " + MAX_PDF_PAGES + " pages for OCR); split the PDF or export CSV/XLSX."),
                            0, 0, 0, true, false, "scanned_pdf", null);
                }
                if (visionExtractor != null) {
                    VisionOutcome outcome = visionExtractor.extractStatement(bytes, "application/pdf");
                    return toVisionParsedStatement(outcome, "gemini_vision_pdf");
                }
                return new ParsedStatement(rows, List.of("PDF contains no extractable text (likely scanned/image-based); manual review required"),
                        0, 0, 0, true, true, "deterministic_pdf", null);
            }
        } catch (InvalidPasswordException e) {
            return new ParsedStatement(rows, List.of("PDF is password-protected/encrypted; upload an unlocked PDF or CSV/XLSX export."),
                    0, 0, 0, true, false, "deterministic_pdf", null);
        } catch (Exception e) {
            return new ParsedStatement(rows, List.of("Unable to read PDF: " + e.getMessage()),
                    0, 0, 0, true, false, "deterministic_pdf", null);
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
                            ar.rawUtr(), ar.normalizedUtr(), ar.amount(), "INR", ar.transactionDate(),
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

        // If a text-based PDF produced no table rows and had no multi-UTR conflict lines
        // (e.g. a single-transaction PhonePe/UPI receipt PDF), try multimodal vision extraction
        // if configured, or deterministic single-receipt parsing.
        if (rows.isEmpty() && !sawMultiUtrLine) {
            if (visionExtractor != null && visionExtractor.isConfigured()) {
                VisionOutcome outcome = visionExtractor.extractStatement(bytes, "application/pdf");
                if (!outcome.acceptedCredits().isEmpty()) {
                    return toVisionParsedStatement(outcome, "gemini_vision_pdf");
                }
            }
            ParsedStatement receiptFallback = tryParseSingleTransactionReceiptText(fullPdfText.toString(), warnings);
            if (receiptFallback != null) {
                return receiptFallback;
            }
        }

        return new ParsedStatement(rows, warnings, totalRows, skipped, failed, false, false, "bank_statement", parserMode, geminiModel);
    }

    private ParsedStatement tryParseSingleTransactionReceiptText(String fullText, List<String> priorWarnings) {
        if (fullText == null || fullText.isBlank()) return null;
        String lower = fullText.toLowerCase(Locale.ROOT);
        boolean looksLikeReceipt = lower.contains("utr") || lower.contains("transaction id")
                || lower.contains("upi") || lower.contains("phonepe") || lower.contains("gpay")
                || lower.contains("google pay") || lower.contains("paytm") || lower.contains("paid to")
                || lower.contains("received from") || lower.contains("transaction successful")
                || lower.contains("₹") || lower.contains("rs.");
        if (!looksLikeReceipt) {
            return null;
        }

        String rawUtr = null;
        String normalizedUtr = null;
        Matcher labeledUtr = RECEIPT_LABELED_UTR_PATTERN.matcher(fullText);
        while (labeledUtr.find()) {
            String candidate = labeledUtr.group(1);
            String norm = UtrNormalizer.normalize(candidate);
            if (UtrNormalizer.isValidLength(norm)) {
                rawUtr = candidate;
                normalizedUtr = norm;
                break;
            }
        }
        if (normalizedUtr == null) {
            Matcher fallbackUtr = PDF_UTR_PATTERN.matcher(fullText);
            if (fallbackUtr.find()) {
                String candidate = fallbackUtr.group(1);
                String norm = UtrNormalizer.normalize(candidate);
                if (UtrNormalizer.isValidLength(norm)) {
                    rawUtr = candidate;
                    normalizedUtr = norm;
                }
            }
        }

        BigDecimal amount = null;
        Matcher amtMatcher = RECEIPT_AMOUNT_PATTERN.matcher(fullText);
        if (amtMatcher.find()) {
            amount = parsePositiveAmountOrNull(amtMatcher.group(1));
        }

        LocalDate txDate = null;
        Matcher dateMatcher = PDF_DATE_PATTERN.matcher(fullText);
        if (dateMatcher.find()) {
            txDate = parseDate(dateMatcher.group(1));
        }

        String paymentApp = detectPaymentApp(lower);
        String direction = (lower.contains("credited to") || lower.contains("received from"))
                ? "credit"
                : (lower.contains("debited from") ? "debit" : "unknown");

        if (normalizedUtr == null && amount == null && txDate == null) {
            return null;
        }

        List<String> missing = new ArrayList<>();
        if (normalizedUtr == null) missing.add("utr");
        if (amount == null) missing.add("amount");
        if (txDate == null) missing.add("transaction_date");
        if (!"credit".equals(direction)) missing.add("direction");

        String extractionStatus = missing.isEmpty() ? "extracted" : "needs_review";
        List<String> warnings = new ArrayList<>(priorWarnings);
        warnings.add("Detected single-transaction receipt"
                + (paymentApp != null ? " (" + paymentApp + ")" : "")
                + "; staged for admin review and explicit credit confirmation.");

        ParsedBankRow candidate = new ParsedBankRow(
                rawUtr,
                normalizedUtr,
                amount,
                "INR",
                txDate,
                null,
                truncate(fullText.replaceAll("\\s+", " ").trim(), 500),
                paymentApp,
                direction,
                "transaction_receipt",
                extractionStatus,
                missing,
                1,
                1,
                "deterministic_receipt",
                truncate(fullText.replaceAll("\\s+", " ").trim(), 500),
                null,
                missing.isEmpty() ? new BigDecimal("0.950") : new BigDecimal("0.600"));

        return new ParsedStatement(
                List.of(candidate),
                warnings,
                1,
                0,
                0,
                false,
                false,
                "transaction_receipt",
                "deterministic_receipt_pdf",
                null);
    }

    private static String detectPaymentApp(String lowerText) {
        if (lowerText.contains("phonepe")) return "PhonePe";
        if (lowerText.contains("google pay") || lowerText.contains("gpay")) return "Google Pay";
        if (lowerText.contains("paytm")) return "Paytm";
        if (lowerText.contains("bhim")) return "BHIM";
        if (lowerText.contains("amazon pay")) return "Amazon Pay";
        if (lowerText.contains("upi")) return "UPI";
        return null;
    }

    private ParsedStatement toVisionParsedStatement(VisionOutcome outcome, String parserMode) {
        List<ParsedBankRow> rows = new ArrayList<>(outcome.acceptedCredits().size());
        for (VisionRow vr : outcome.acceptedCredits()) {
            rows.add(new ParsedBankRow(
                    vr.rawUtr(),
                    vr.normalizedUtr(),
                    vr.amount(),
                    vr.currency(),
                    vr.transactionDate(),
                    vr.payerName(),
                    vr.narration(),
                    vr.paymentApp(),
                    vr.direction(),
                    vr.recordType(),
                    vr.extractionStatus(),
                    vr.missingFields(),
                    vr.rowNumber(),
                    vr.pageNumber(),
                    "gemini_vision",
                    vr.rawText(),
                    outcome.modelUsed(),
                    BigDecimal.valueOf(vr.confidence())));
        }
        boolean unreadable = rows.isEmpty() && outcome.aiUnavailable();
        return new ParsedStatement(
                rows,
                outcome.warnings(),
                outcome.totalRowsObserved(),
                outcome.rowsSkippedDebit(),
                outcome.rowsFailed(),
                unreadable,
                outcome.aiUnavailable(),
                outcome.invoked(),
                outcome.geminiStatus(),
                outcome.geminiErrorCategory(),
                rows.size(),
                outcome.documentType(),
                parserMode,
                outcome.modelUsed());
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

    private static char detectDelimiter(String headerLine) {
        int commas = 0, semis = 0, tabs = 0;
        for (int i = 0; i < headerLine.length(); i++) {
            char c = headerLine.charAt(i);
            if (c == ',') commas++;
            else if (c == ';') semis++;
            else if (c == '\t') tabs++;
        }
        if (tabs > commas && tabs >= semis) return '\t';
        if (semis > commas) return ';';
        return ',';
    }

    private static List<String> splitDelimitedLine(String line, char delimiter) {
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
            } else if (c == delimiter && !inQuotes) {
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
