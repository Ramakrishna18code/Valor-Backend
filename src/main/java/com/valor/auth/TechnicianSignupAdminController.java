package com.valor.auth;

import com.valor.response.ApiResponse;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/technicians")
class TechnicianSignupAdminController {
    private final TechnicianApplicationService service;
    TechnicianSignupAdminController(TechnicianApplicationService service) { this.service = service; }
    @GetMapping("/{technicianId}/signup-application")
    ApiResponse<TechnicianApplicationService.ApplicationView> application(@PathVariable Long technicianId) { return ApiResponse.success("Technician signup application", service.adminApplicationForTechnician(technicianId), 200); }
    @GetMapping("/{technicianId}/signup-application/documents/{documentId}")
    ResponseEntity<Resource> document(@PathVariable Long technicianId, @PathVariable Long documentId) {
        var file = service.downloadDocumentForTechnician(technicianId, documentId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType())).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(file.filename()).build().toString()).header("X-Content-Type-Options", "nosniff").body(file.resource());
    }
}
