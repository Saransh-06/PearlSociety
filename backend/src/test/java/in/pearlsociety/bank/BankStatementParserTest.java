package in.pearlsociety.bank;

import in.pearlsociety.bank.BankStatementParser.ParsedStatement;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class BankStatementParserTest {

    private final BankStatementParser parser = new BankStatementParser();

    @Test
    void parseCsv_importsCreditsSkipsDebitsAndFlagsAmbiguousRows() {
        String csv = """
                Date,UTR,Credit,Debit,Narration
                2026-11-18,TXN12345678,3000.00,,UPI/TXN12345678/Rahul
                2026-11-18,TXNDEBIT001,,500.00,Electricity Bill
                2026-11-18,TXNAMBIG01,1000.00,100.00,Ambiguous both columns
                2026-11-18,BAD,2000.00,,Short UTR
                bad-date,TXN99998888,1500.00,,Bad date
                """;

        ParsedStatement result = parser.parse(csv.getBytes(StandardCharsets.UTF_8), "csv");

        assertFalse(result.unreadablePdf());
        assertEquals(1, result.rows().size());
        assertEquals("TXN12345678", result.rows().getFirst().normalizedUtr());
        assertEquals(new BigDecimal("3000.00"), result.rows().getFirst().amount());
        assertEquals(3, result.rowsFailed());
        assertEquals(3, result.warnings().size());
    }

    @Test
    void parsePdf_textBasedPdf_extractsCreditAndSkipsDebit() throws Exception {
        byte[] pdfBytes = createPdfWithLines(
                "PEARL SOCIETY BANK STATEMENT",
                "18/11/2026 UPI TXN12345678 CR 3000.00",
                "18/11/2026 ATM WDL TXN00000001 DR 500.00"
        );

        ParsedStatement result = parser.parse(pdfBytes, "pdf");

        assertFalse(result.unreadablePdf());
        assertEquals(1, result.rows().size());
        assertEquals("TXN12345678", result.rows().getFirst().normalizedUtr());
        assertEquals(new BigDecimal("3000.00"), result.rows().getFirst().amount());
    }

    @Test
    void parsePdf_scannedOrBlankPdf_flaggedAsUnreadable() throws Exception {
        byte[] blankPdf = createPdfWithLines();
        ParsedStatement result = parser.parse(blankPdf, "pdf");

        assertTrue(result.unreadablePdf());
        assertTrue(result.rows().isEmpty());
    }

    @Test
    void parsePdf_multiUtrNarrationLine_flaggedForManualReviewInsteadOfPickingFirst() throws Exception {
        byte[] pdfBytes = createPdfWithLines(
                "PEARL SOCIETY BANK STATEMENT",
                "18/11/2026 UPI TXN12345678 / TXN99887766 CR 3000.00"
        );

        ParsedStatement result = parser.parse(pdfBytes, "pdf");

        assertFalse(result.unreadablePdf());
        assertTrue(result.rows().isEmpty());
        assertEquals(1, result.rowsFailed());
        assertFalse(result.warnings().isEmpty());
    }

    private static byte[] createPdfWithLines(String... lines) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            if (lines.length > 0) {
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                    cs.newLineAtOffset(50, 700);
                    for (String line : lines) {
                        cs.showText(line);
                        cs.newLineAtOffset(0, -16);
                    }
                    cs.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
