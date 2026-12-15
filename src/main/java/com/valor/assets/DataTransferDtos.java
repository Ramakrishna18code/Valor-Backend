package com.valor.assets;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;

final class DataTransferDtos {
    private DataTransferDtos() {}
    static final String FORMAT = "valor-admin-data";
    static final int VERSION = 1;

    record ExportDocument(String format, int schemaVersion, Instant exportedAt,
                          Map<String, List<JsonNode>> entities) {}
    record ValidationIssue(String entity, String recordRef, String field, String message) {}
    record Preview(String format, int schemaVersion, Instant exportedAt,
                   Map<String, Integer> counts, List<ValidationIssue> errors,
                   List<ValidationIssue> warnings, boolean importable) {}
    record ImportResult(Map<String, Integer> imported, Map<String, Long> idMap) {}
}
