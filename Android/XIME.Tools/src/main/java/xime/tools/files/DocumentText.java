package xime.tools.files;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;

/**
 * The words of an Office (docx, pptx, xlsx) or OpenDocument (odt, odp, ods) file, without layout or pictures.
 * No Android classes.
 */
public final class DocumentText {
    private DocumentText() {
    }

    /** Enough for a long book; keeps the text view responsive. */
    public static final int LIMIT = 400_000;

    public static boolean supports(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        return name.endsWith(".docx") || name.endsWith(".pptx") || name.endsWith(".xlsx")
                || name.endsWith(".odt") || name.endsWith(".odp") || name.endsWith(".ods");
    }

    public static String read(File file) throws IOException {
        String name = file.getName().toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        try (ZipFile zip = new ZipFile(file)) {
            if (name.endsWith(".docx")) {
                parse(zip, "word/document.xml", new Text(out));
            } else if (name.endsWith(".pptx")) {
                int slide = 1;
                for (String part : numbered(zip, "ppt/slides/slide")) {
                    out.append("— Slide ").append(slide++).append(" —\n");
                    parse(zip, part, new Text(out));
                    out.append('\n');
                    if (out.length() > LIMIT) break;
                }
            } else if (name.endsWith(".xlsx")) {
                List<String> shared = new ArrayList<>();
                if (zip.getEntry("xl/sharedStrings.xml") != null) {
                    parse(zip, "xl/sharedStrings.xml", new SharedStrings(shared));
                }
                int sheet = 1;
                for (String part : numbered(zip, "xl/worksheets/sheet")) {
                    out.append("— Sheet ").append(sheet++).append(" —\n");
                    parse(zip, part, new Sheet(out, shared));
                    out.append('\n');
                    if (out.length() > LIMIT) break;
                }
            } else {
                parse(zip, "content.xml", new Text(out));
            }
        }
        if (out.length() > LIMIT) {
            out.setLength(LIMIT);
            out.append("\n\n[Shortened. Use \"Open with\" for the whole document.]");
        }
        return out.toString();
    }

    /** Parts such as slide1.xml, slide2.xml … slide10.xml in number order. */
    private static List<String> numbered(ZipFile zip, String prefix) {
        List<String> names = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            String n = entries.nextElement().getName();
            if (n.startsWith(prefix) && n.endsWith(".xml")
                    && n.substring(prefix.length(), n.length() - 4).matches("\\d+")) {
                names.add(n);
            }
        }
        names.sort((a, b) -> Integer.compare(Integer.parseInt(a.substring(prefix.length(), a.length() - 4)),
                Integer.parseInt(b.substring(prefix.length(), b.length() - 4))));
        return names;
    }

    private static void parse(ZipFile zip, String part, DefaultHandler handler) throws IOException {
        ZipEntry entry = zip.getEntry(part);
        if (entry == null) throw new IOException("Not a valid document: " + part + " is missing");
        try (InputStream in = zip.getInputStream(entry)) {
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(false);
            XMLReader reader = factory.newSAXParser().getXMLReader();
            reader.setContentHandler(handler);
            // A document must not make the parser fetch files or addresses.
            reader.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
            reader.parse(new InputSource(in));
        } catch (StopParsing enough) {
            // The limit was reached.
        } catch (SAXException | ParserConfigurationException e) {
            throw new IOException("Cannot read the document: " + e.getMessage(), e);
        }
    }

    private static final class StopParsing extends SAXException {
    }

    /** Word, PowerPoint and OpenDocument text: runs inside paragraphs. */
    private static final class Text extends DefaultHandler {
        private final StringBuilder out;
        private int inside;

        Text(StringBuilder out) {
            this.out = out;
        }

        private static boolean holdsText(String tag) {
            return tag.equals("w:t") || tag.equals("a:t") || tag.equals("text:p") || tag.equals("text:h");
        }

        @Override
        public void startElement(String uri, String local, String tag, Attributes attributes) {
            if (holdsText(tag)) inside++;
            else if (tag.equals("w:tab") || tag.equals("text:tab")) out.append('\t');
            else if (tag.equals("w:br") || tag.equals("text:line-break")) out.append('\n');
            else if (tag.equals("text:s")) out.append(' ');
        }

        @Override
        public void endElement(String uri, String local, String tag) throws SAXException {
            if (holdsText(tag)) inside--;
            if (tag.equals("w:p") || tag.equals("a:p") || tag.equals("text:p") || tag.equals("text:h")) {
                out.append('\n');
            } else if (tag.equals("table:table-cell")) {
                out.append('\t');
            }
            if (out.length() > LIMIT) throw new StopParsing();
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (inside > 0) out.append(ch, start, length);
        }
    }

    private static final class SharedStrings extends DefaultHandler {
        private final List<String> strings;
        private final StringBuilder current = new StringBuilder();
        private boolean inside;

        SharedStrings(List<String> strings) {
            this.strings = strings;
        }

        @Override
        public void startElement(String uri, String local, String tag, Attributes attributes) {
            if (tag.equals("si")) current.setLength(0);
            if (tag.equals("t")) inside = true;
        }

        @Override
        public void endElement(String uri, String local, String tag) {
            if (tag.equals("t")) inside = false;
            if (tag.equals("si")) strings.add(current.toString());
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (inside) current.append(ch, start, length);
        }
    }

    /** One worksheet: cells separated by tabs, rows by new lines. */
    private static final class Sheet extends DefaultHandler {
        private final StringBuilder out;
        private final List<String> shared;
        private final StringBuilder value = new StringBuilder();
        private String type;
        private boolean inside;

        Sheet(StringBuilder out, List<String> shared) {
            this.out = out;
            this.shared = shared;
        }

        @Override
        public void startElement(String uri, String local, String tag, Attributes attributes) {
            if (tag.equals("c")) {
                type = attributes.getValue("t");
                value.setLength(0);
            }
            if (tag.equals("v") || tag.equals("t")) inside = true;
        }

        @Override
        public void endElement(String uri, String local, String tag) throws SAXException {
            if (tag.equals("v") || tag.equals("t")) inside = false;
            if (tag.equals("c")) {
                String cell = value.toString();
                if ("s".equals(type) && cell.matches("\\d{1,9}") && Integer.parseInt(cell) < shared.size()) {
                    cell = shared.get(Integer.parseInt(cell));
                }
                out.append(cell).append('\t');
            }
            if (tag.equals("row")) out.append('\n');
            if (out.length() > LIMIT) throw new StopParsing();
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (inside) value.append(ch, start, length);
        }
    }
}
