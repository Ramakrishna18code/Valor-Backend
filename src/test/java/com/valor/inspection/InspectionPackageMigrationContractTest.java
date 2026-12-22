package com.valor.inspection;

import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Deterministic migration contract checks; does not connect to any database. */
class InspectionPackageMigrationContractTest {
    private String migration(String name) throws Exception {
        return Files.readString(Path.of("src/main/resources/db/migration", name), StandardCharsets.UTF_8).toLowerCase();
    }

    @Test void versionMigrationRemovesSinglePackageConstraintAndAddsLineage() throws Exception {
        String sql = migration("V88__versioned_inspection_packages.sql");
        assertTrue(sql.contains("drop index uk_inspection_package_request"));
        assertTrue(sql.contains("previous_package_id"));
        assertTrue(sql.contains("active boolean"));
    }

    @Test void correctionMigrationRetainsReasonAndPackageOwner() throws Exception {
        String sql = migration("V89__inspection_correction_requests.sql");
        assertTrue(sql.contains("package_id bigint not null"));
        assertTrue(sql.contains("requested_by_user_id bigint not null"));
        assertTrue(sql.contains("reason varchar(1000) not null"));
        assertTrue(sql.contains("status varchar(20) not null"));
    }

    @Test void attachmentMigrationIsNullableAndForeignKeyed() throws Exception {
        String sql = migration("V90__inspection_package_attachment_association.sql");
        assertTrue(sql.contains("inspection_package_id bigint null"));
        assertTrue(sql.contains("references inspection_packages(id)"));
        assertTrue(sql.contains("idx_request_attachment_inspection_package"));
    }
}
