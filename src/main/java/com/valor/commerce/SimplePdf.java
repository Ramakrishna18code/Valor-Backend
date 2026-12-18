package com.valor.commerce;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Small, self-contained PDF writer for the application's text documents. */
final class SimplePdf {
    private static final int PAGE_WIDTH = 612;
    private static final int PAGE_HEIGHT = 792;
    private static final int LEFT = 52;
    private static final int TOP = 738;
    private static final int BOTTOM = 65;

    private SimplePdf() {}

    static byte[] create(String text) {
        List<String> pages = new ArrayList<>();
        StringBuilder content = new StringBuilder();
        int y = TOP;
        String[] paragraphs = (text == null ? "" : text).replace("\r", "").split("\n", -1);
        for (int index = 0; index < paragraphs.length; index++) {
            String paragraph = paragraphs[index];
            boolean title = index == 0;
            boolean total = paragraph.startsWith("Total:");
            int fontSize = title ? 18 : total ? 13 : 10;
            int maxChars = title ? 50 : total ? 70 : 91;
            if (title) y -= 6;
            else if (total) y -= 8;
            for (String line : wrap(paragraph, maxChars)) {
                if (y < BOTTOM) {
                    pages.add(content.toString());
                    content = new StringBuilder();
                    y = TOP;
                }
                if (title || total) content.append("0.06 0.19 0.39 rg\n");
                else content.append("0.15 0.24 0.37 rg\n");
                content.append("BT /F").append(title || total ? 2 : 1).append(' ')
                        .append(fontSize).append(" Tf 1 0 0 1 ").append(LEFT).append(' ')
                        .append(y).append(" Tm (").append(escape(line)).append(") Tj ET\n");
                y -= title ? 27 : total ? 22 : 17;
            }
            if (title) {
                content.append("0.82 0.87 0.94 RG 0.7 w ").append(LEFT).append(' ')
                        .append(y + 9).append(" m ").append(PAGE_WIDTH - LEFT)
                        .append(' ').append(y + 9).append(" l S\n");
                y -= 10;
            }
        }
        pages.add(content.toString());
        return document(pages);
    }

    private static List<String> wrap(String text, int maxChars) {
        List<String> lines = new ArrayList<>();
        String remaining = text == null ? "" : text.trim();
        if (remaining.isEmpty()) return List.of("");
        while (remaining.length() > maxChars) {
            int cut = remaining.lastIndexOf(' ', maxChars);
            if (cut < maxChars / 2) cut = maxChars;
            lines.add(remaining.substring(0, cut).trim());
            remaining = remaining.substring(cut).trim();
        }
        lines.add(remaining);
        return lines;
    }

    private static String escape(String value) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == '(' || c == ')') result.append('\\');
            result.append(c >= 32 && c <= 255 ? c : '?');
        }
        return result.toString();
    }

    private static byte[] document(List<String> pages) {
        List<byte[]> objects = new ArrayList<>();
        objects.add(bytes("<< /Type /Catalog /Pages 2 0 R >>"));
        StringBuilder kids = new StringBuilder();
        for (int page = 0; page < pages.size(); page++) kids.append(5 + page * 2).append(" 0 R ");
        objects.add(bytes("<< /Type /Pages /Count " + pages.size() + " /Kids [" + kids + "] >>"));
        objects.add(bytes("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"));
        objects.add(bytes("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>"));
        for (int page = 0; page < pages.size(); page++) {
            int contentObject = 6 + page * 2;
            objects.add(bytes("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + PAGE_WIDTH + " "
                    + PAGE_HEIGHT + "] /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents "
                    + contentObject + " 0 R >>"));
            byte[] stream = bytes(pages.get(page));
            ByteArrayOutputStream streamObject = new ByteArrayOutputStream();
            write(streamObject, "<< /Length " + stream.length + " >>\nstream\n");
            streamObject.writeBytes(stream);
            write(streamObject, "endstream");
            objects.add(streamObject.toByteArray());
        }
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        write(pdf, "%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n");
        List<Integer> offsets = new ArrayList<>();
        offsets.add(0);
        for (int i = 0; i < objects.size(); i++) {
            offsets.add(pdf.size());
            write(pdf, (i + 1) + " 0 obj\n");
            pdf.writeBytes(objects.get(i));
            write(pdf, "\nendobj\n");
        }
        int xref = pdf.size();
        write(pdf, "xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n");
        for (int i = 1; i < offsets.size(); i++) {
            write(pdf, String.format(java.util.Locale.ROOT, "%010d 00000 n \n", offsets.get(i)));
        }
        write(pdf, "trailer\n<< /Size " + (objects.size() + 1)
                + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        return pdf.toByteArray();
    }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.ISO_8859_1); }
    private static void write(ByteArrayOutputStream output, String value) { output.writeBytes(bytes(value)); }
}
