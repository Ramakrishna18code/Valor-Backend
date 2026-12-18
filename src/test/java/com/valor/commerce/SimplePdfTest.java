package com.valor.commerce;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class SimplePdfTest {
    @Test
    void separatesLinesAndWritesAValidCrossReferenceTable() {
        byte[] bytes = SimplePdf.create("VALOR INVOICE\nInvoice number: INV-001\nTotal: 12154.00 INR");
        String pdf = new String(bytes, StandardCharsets.ISO_8859_1);
        assertTrue(pdf.startsWith("%PDF-1.4"));
        assertTrue(pdf.contains("(VALOR INVOICE) Tj ET"));
        assertTrue(pdf.contains("(Invoice number: INV-001) Tj ET"));
        assertTrue(pdf.contains("(Total: 12154.00 INR) Tj ET"));
        assertTrue(pdf.contains("732 Tm (VALOR INVOICE)"));
        assertFalse(pdf.contains("732 Tm (Invoice number: INV-001)"));
        int startxref = Integer.parseInt(pdf.substring(pdf.lastIndexOf("startxref\n") + 10, pdf.lastIndexOf("\n%%EOF")).trim());
        assertTrue(pdf.substring(startxref).startsWith("xref\n"));
    }

    @Test
    void wrapsLongTextAndCreatesMorePagesWhenNeeded() {
        String text = IntStream.range(0, 100).mapToObj(i -> "Invoice item " + i + " has a long descriptive title for the customer")
                .collect(Collectors.joining("\n"));
        String pdf = new String(SimplePdf.create(text), StandardCharsets.ISO_8859_1);
        assertTrue(pdf.contains("/Count 3") || pdf.contains("/Count 4"));
        assertTrue(pdf.contains("(Invoice item 99 has a long descriptive title for the customer) Tj ET"));
    }
}
