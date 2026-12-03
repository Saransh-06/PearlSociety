package in.pearlsociety.bank;

import in.pearlsociety.auth.AuthException;
import org.springframework.http.HttpStatus;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Lightweight, XXE-hardened OOXML (.xlsx) reader using only JDK ZIP and DOM APIs.
 * Reads {@code xl/sharedStrings.xml} and the first worksheet ({@code xl/worksheets/sheet1.xml}
 * or first matching {@code xl/worksheets/sheet*.xml}) into tabular string rows.
 */
public final class XlsxStatementReader {

    private static final int MAX_XML_ENTRY_BYTES = 15 * 1024 * 1024;
    private static final int MAX_ROWS = 10_000;

    private XlsxStatementReader() {}

    public static List<List<String>> readFirstSheetRows(byte[] xlsxBytes) {
        byte[] sharedStringsBytes = null;
        byte[] firstSheetBytes = null;
        String firstSheetName = null;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(xlsxBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                if ("xl/sharedStrings.xml".equals(name)) {
                    sharedStringsBytes = readBounded(zis);
                } else if (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml")) {
                    if ("xl/worksheets/sheet1.xml".equals(name)
                            || firstSheetName == null
                            || name.compareTo(firstSheetName) < 0) {
                        firstSheetName = name;
                        firstSheetBytes = readBounded(zis);
                    }
                }
            }
        } catch (AuthException ae) {
            throw ae;
        } catch (Exception e) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_XLSX",
                    "Unable to read .xlsx spreadsheet: " + e.getMessage());
        }

        if (firstSheetBytes == null) {
            throw new AuthException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "INVALID_FORMAT",
                    "Uploaded ZIP/office file is not a valid .xlsx bank statement (no worksheet found)");
        }

        try {
            List<String> sharedStrings = sharedStringsBytes != null
                    ? parseSharedStrings(sharedStringsBytes)
                    : List.of();
            return parseSheetRows(firstSheetBytes, sharedStrings);
        } catch (AuthException ae) {
            throw ae;
        } catch (Exception e) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_XLSX",
                    "Malformed .xlsx worksheet XML: " + e.getMessage());
        }
    }

    private static byte[] readBounded(ZipInputStream zis) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int read;
        while ((read = zis.read(buf)) != -1) {
            total += read;
            if (total > MAX_XML_ENTRY_BYTES) {
                throw new AuthException(HttpStatus.PAYLOAD_TOO_LARGE, "XLSX_TOO_LARGE",
                        "Spreadsheet XML content exceeds safe decompression limit");
            }
            out.write(buf, 0, read);
        }
        return out.toByteArray();
    }

    private static Document parseXml(byte[] xmlBytes) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        dbf.setNamespaceAware(false);
        return dbf.newDocumentBuilder().parse(new ByteArrayInputStream(xmlBytes));
    }

    private static List<String> parseSharedStrings(byte[] bytes) throws Exception {
        Document doc = parseXml(bytes);
        NodeList siNodes = doc.getElementsByTagName("si");
        List<String> strings = new ArrayList<>(siNodes.getLength());
        for (int i = 0; i < siNodes.getLength(); i++) {
            Element si = (Element) siNodes.item(i);
            NodeList tNodes = si.getElementsByTagName("t");
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < tNodes.getLength(); j++) {
                sb.append(tNodes.item(j).getTextContent());
            }
            strings.add(sb.toString());
        }
        return strings;
    }

    private static List<List<String>> parseSheetRows(byte[] bytes, List<String> sharedStrings) throws Exception {
        Document doc = parseXml(bytes);
        NodeList rowNodes = doc.getElementsByTagName("row");
        List<List<String>> rows = new ArrayList<>();
        int limit = Math.min(rowNodes.getLength(), MAX_ROWS);
        for (int i = 0; i < limit; i++) {
            Element rowEl = (Element) rowNodes.item(i);
            NodeList cellNodes = rowEl.getElementsByTagName("c");
            List<String> row = new ArrayList<>();
            for (int j = 0; j < cellNodes.getLength(); j++) {
                Element cell = (Element) cellNodes.item(j);
                String ref = cell.getAttribute("r");
                int colIdx = columnIndexFromRef(ref);
                if (colIdx < 0) {
                    colIdx = row.size();
                }
                while (row.size() <= colIdx) {
                    row.add("");
                }
                row.set(colIdx, extractCellValue(cell, sharedStrings));
            }
            rows.add(row);
        }
        return rows;
    }

    private static String extractCellValue(Element cell, List<String> sharedStrings) {
        String type = cell.getAttribute("t");
        if ("inlineStr".equals(type)) {
            NodeList tNodes = cell.getElementsByTagName("t");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < tNodes.getLength(); i++) {
                sb.append(tNodes.item(i).getTextContent());
            }
            return sb.toString().trim();
        }
        NodeList vNodes = cell.getElementsByTagName("v");
        if (vNodes.getLength() == 0) {
            return "";
        }
        String raw = vNodes.item(0).getTextContent();
        if (raw == null) return "";
        if ("s".equals(type)) {
            try {
                int idx = Integer.parseInt(raw.trim());
                if (idx >= 0 && idx < sharedStrings.size()) {
                    return sharedStrings.get(idx).trim();
                }
            } catch (NumberFormatException ignored) {
                return "";
            }
        }
        return raw.trim();
    }

    private static int columnIndexFromRef(String ref) {
        if (ref == null || ref.isBlank()) return -1;
        int col = 0;
        boolean found = false;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                found = true;
                col = col * 26 + (c - 'A' + 1);
            } else if (c >= 'a' && c <= 'z') {
                found = true;
                col = col * 26 + (c - 'a' + 1);
            } else {
                break;
            }
        }
        return found ? col - 1 : -1;
    }
}
