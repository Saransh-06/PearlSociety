package in.pearlsociety.bank;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.ai.BankStatementVisionExtractor;
import in.pearlsociety.ai.GeminiHttpSupport;
import in.pearlsociety.auth.AuthException;
import in.pearlsociety.bank.BankStatementParser.ParsedStatement;
import in.pearlsociety.storage.FileSniffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class BankStatementFormatsAndVisionTest {

    @Test
    void fileSniffer_detectsCsvXlsxPdfImagesAndRejectsOle2OrUnsupported() {
        assertEquals("csv", FileSniffer.detectBankStatementType("Date,UTR,Credit\n2026-12-01,406215735118,27.00\n".getBytes(StandardCharsets.UTF_8)));
        assertEquals("csv", FileSniffer.detectBankStatementType("Date;UTR;Credit\n2026-12-01;406215735118;27.00\n".getBytes(StandardCharsets.UTF_8)));
        assertEquals("pdf", FileSniffer.detectBankStatementType("%PDF-1.4\n".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("xlsx", FileSniffer.detectBankStatementType(new byte[]{'P', 'K', 0x03, 0x04, 0x14, 0x00}));
        assertEquals("png", FileSniffer.detectBankStatementType(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}));
        assertEquals("jpg", FileSniffer.detectBankStatementType(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00}));
        assertEquals("webp", FileSniffer.detectBankStatementType(new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'}));

        AuthException legacyXls = assertThrows(AuthException.class, () ->
                FileSniffer.detectBankStatementType(new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 0, 0, 0, 0}));
        assertEquals(415, legacyXls.status().value());

        AuthException randomBin = assertThrows(AuthException.class, () ->
                FileSniffer.detectBankStatementType(new byte[]{0x00, 0x01, 0x02, 0x03}));
        assertEquals(415, randomBin.status().value());
    }

    @Test
    void xlsxParser_extractsCreditsSkipsDebitsAndNormalizesUtr() throws Exception {
        byte[] xlsx = buildMinimalXlsx(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <si><t>Date</t></si>
                  <si><t>UTR</t></si>
                  <si><t>Credit</t></si>
                  <si><t>Debit</t></si>
                  <si><t>Payer Name</t></si>
                  <si><t>2026-12-01</t></si>
                  <si><t>utr 4062-1573-5118</t></si>
                  <si><t>Asha Sharma</t></si>
                  <si><t>2026-12-02</t></si>
                  <si><t>TXN99887766</t></si>
                  <si><t>Bank Charge</t></si>
                </sst>
                """,
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1" t="s"><v>0</v></c>
                      <c r="B1" t="s"><v>1</v></c>
                      <c r="C1" t="s"><v>2</v></c>
                      <c r="D1" t="s"><v>3</v></c>
                      <c r="E1" t="s"><v>4</v></c>
                    </row>
                    <row r="2">
                      <c r="A2" t="s"><v>5</v></c>
                      <c r="B2" t="s"><v>6</v></c>
                      <c r="C2"><v>27.00</v></c>
                      <c r="E2" t="s"><v>7</v></c>
                    </row>
                    <row r="3">
                      <c r="A3" t="s"><v>8</v></c>
                      <c r="B3" t="s"><v>9</v></c>
                      <c r="D3"><v>50.00</v></c>
                      <c r="E3" t="s"><v>10</v></c>
                    </row>
                  </sheetData>
                </worksheet>
                """);

        BankStatementParser parser = new BankStatementParser();
        ParsedStatement parsed = parser.parse(xlsx, "xlsx");
        assertEquals("deterministic_xlsx", parsed.parserMode());
        assertEquals(2, parsed.totalRowsParsed());
        assertEquals(1, parsed.rowsSkipped());
        assertEquals(0, parsed.rowsFailed());
        assertEquals(1, parsed.rows().size());
        assertEquals("UTR406215735118", parsed.rows().getFirst().normalizedUtr());
        assertEquals(0, new BigDecimal("27.00").compareTo(parsed.rows().getFirst().amount()));
    }

    @Test
    void pdfParser_handlesEncryptedPdfAndScannedPdfWithVisionFallback() throws Exception {
        byte[] encryptedPdf;
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            StandardProtectionPolicy spp = new StandardProtectionPolicy("owner123", "user123", new AccessPermission());
            doc.protect(spp);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            encryptedPdf = out.toByteArray();
        }

        BankStatementParser noVision = new BankStatementParser();
        ParsedStatement encryptedRes = noVision.parse(encryptedPdf, "pdf");
        assertTrue(encryptedRes.unreadablePdf());
        assertTrue(encryptedRes.warnings().getFirst().toLowerCase().contains("password-protected"));

        byte[] scannedBlankPdf;
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            scannedBlankPdf = out.toByteArray();
        }

        @SuppressWarnings("unchecked")
        HttpClient client = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<String> r200 = mock(HttpResponse.class);
        when(r200.statusCode()).thenReturn(200);
        when(r200.body()).thenReturn("""
                {"candidates":[{"content":{"parts":[{"text":"{\\"rows\\":[{\\"row_number\\":1,\\"page_number\\":1,\\"transaction_date\\":\\"2026-12-01\\",\\"amount\\":27.00,\\"currency\\":\\"INR\\",\\"direction\\":\\"credit\\",\\"utr\\":\\"406215735118\\",\\"narration\\":\\"UPI CREDIT\\",\\"payer_name\\":\\"Resident\\",\\"confidence\\":0.95},{\\"row_number\\":2,\\"page_number\\":1,\\"transaction_date\\":\\"2026-12-01\\",\\"amount\\":15.00,\\"currency\\":\\"INR\\",\\"direction\\":\\"debit\\",\\"utr\\":\\"999999999999\\",\\"narration\\":\\"DEBIT\\",\\"payer_name\\":null,\\"confidence\\":0.95}]}"}]}}]}
                """);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(r200);

        ObjectMapper mapper = new ObjectMapper();
        GeminiHttpSupport support = new GeminiHttpSupport(
                mapper, client, "test-key", "gemini-3.5-flash-lite",
                "https://generativelanguage.googleapis.com/v1beta", 5, 1, 60, 0L);
        BankStatementVisionExtractor vision = new BankStatementVisionExtractor(mapper, support, true);
        BankStatementParser withVision = new BankStatementParser(null, vision);

        ParsedStatement scannedRes = withVision.parse(scannedBlankPdf, "pdf");
        assertFalse(scannedRes.unreadablePdf());
        assertEquals("gemini_vision_pdf", scannedRes.parserMode());
        assertEquals(1, scannedRes.rows().size());
        assertEquals(1, scannedRes.rowsSkipped());
        assertEquals("406215735118", scannedRes.rows().getFirst().normalizedUtr());

        @SuppressWarnings("unchecked")
        HttpResponse<String> r404 = mock(HttpResponse.class);
        when(r404.statusCode()).thenReturn(404);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(r404);

        ParsedStatement image404 = withVision.parse(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}, "png");
        assertTrue(image404.aiUnavailable());
        assertTrue(image404.rows().isEmpty());
        assertTrue(image404.warnings().getFirst().contains("HTTP 404"));
    }

    @Test
    void pdfParser_readsMultiPageTextPdf() throws Exception {
        byte[] multiPagePdf;
        try (PDDocument doc = new PDDocument()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (int p = 1; p <= 2; p++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(font, 11);
                    cs.newLineAtOffset(50, 700);
                    cs.showText("2026-12-0" + p + " UPI 40621573511" + p + " Rs. 1500.00 CR");
                    cs.endText();
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            multiPagePdf = out.toByteArray();
        }

        BankStatementParser parser = new BankStatementParser();
        ParsedStatement parsed = parser.parse(multiPagePdf, "pdf");
        assertFalse(parsed.unreadablePdf());
        assertEquals(2, parsed.rows().size());
        assertEquals(1, parsed.rows().get(0).sourcePageNumber());
        assertEquals(2, parsed.rows().get(1).sourcePageNumber());
    }

    @Test
    void pdfParser_extractsSingleTransactionPhonePeStyleReceiptPdf() throws Exception {
        byte[] receiptPdf;
        try (PDDocument doc = new PDDocument()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 11);
                cs.setLeading(16f);
                cs.newLineAtOffset(50, 720);
                cs.showText("PhonePe Transaction Receipt");
                cs.newLine();
                cs.showText("Transaction Successful");
                cs.newLine();
                cs.showText("01 Dec 2026");
                cs.newLine();
                cs.showText("Paid to Pearl Society");
                cs.newLine();
                cs.showText("Rs. 27");
                cs.newLine();
                cs.showText("UTR: 406215735118");
                cs.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            receiptPdf = out.toByteArray();
        }

        BankStatementParser parser = new BankStatementParser();
        ParsedStatement parsed = parser.parse(receiptPdf, "pdf");
        assertFalse(parsed.unreadablePdf());
        assertEquals("transaction_receipt", parsed.documentType());
        assertEquals(1, parsed.rows().size());
        assertEquals("406215735118", parsed.rows().getFirst().normalizedUtr());
        assertEquals(0, new BigDecimal("27").compareTo(parsed.rows().getFirst().amount()));
        assertEquals("PhonePe", parsed.rows().getFirst().paymentApp());
        assertEquals("transaction_receipt", parsed.rows().getFirst().recordType());
        assertEquals("needs_review", parsed.rows().getFirst().extractionStatus());
    }

    @Test
    @SuppressWarnings("unchecked")
    void visionExtractor_receiptWithMissingDate_stagesNeedsReviewWithoutInventingDate() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<String> r200 = mock(HttpResponse.class);
        when(r200.statusCode()).thenReturn(200);
        when(r200.body()).thenReturn("""
                {"candidates":[{"content":{"parts":[{"text":"{\\"document_type\\":\\"transaction_receipt\\",\\"rows\\":[{\\"row_number\\":1,\\"page_number\\":1,\\"transaction_date\\":null,\\"amount\\":27,\\"currency\\":\\"INR\\",\\"direction\\":\\"unknown\\",\\"utr\\":\\"406215735118\\",\\"narration\\":\\"Paid to Society\\",\\"payer_name\\":\\"Resident\\",\\"payment_app\\":\\"PhonePe\\",\\"confidence\\":0.90}]}"}]}}]}
                """);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(r200);

        ObjectMapper mapper = new ObjectMapper();
        GeminiHttpSupport support = new GeminiHttpSupport(
                mapper, client, "test-key", "gemini-3.5-flash-lite",
                "https://generativelanguage.googleapis.com/v1beta", 5, 1, 60, 0L);
        BankStatementVisionExtractor vision = new BankStatementVisionExtractor(mapper, support, true);

        BankStatementVisionExtractor.VisionOutcome outcome = vision.extractStatement(
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}, "image/png");
        assertEquals("transaction_receipt", outcome.documentType());
        assertEquals(1, outcome.acceptedCredits().size());
        assertNull(outcome.acceptedCredits().getFirst().transactionDate());
        assertEquals("needs_review", outcome.acceptedCredits().getFirst().extractionStatus());
        assertTrue(outcome.acceptedCredits().getFirst().missingFields().contains("transaction_date"));
    }

    private static byte[] buildMinimalXlsx(String sharedStringsXml, String sheet1Xml) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("xl/sharedStrings.xml"));
            zos.write(sharedStringsXml.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            zos.write(sheet1Xml.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }
}
