package com.valor.workflow;

import com.valor.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class InspectionPackageController {
    private final InspectionPackageService service;
    private final com.valor.workflow.ServiceRequestEngagementService engagement;
    InspectionPackageController(InspectionPackageService service, com.valor.workflow.ServiceRequestEngagementService engagement) { this.service = service; this.engagement = engagement; }

    @GetMapping("/technician/me/jobs/{id}/inspection-package")
    ApiResponse<InspectionPackageDtos.View> technicianView(@PathVariable Long id) { return ApiResponse.success("Inspection package", service.technicianView(id), 200); }

    @PutMapping("/technician/me/jobs/{id}/inspection-package/draft")
    ApiResponse<InspectionPackageDtos.View> draft(@PathVariable Long id, @Valid @RequestBody InspectionPackageDtos.Draft input) { return ApiResponse.success("Inspection draft saved", service.draft(id, input), 200); }

    @PostMapping("/technician/me/jobs/{id}/inspection-package/submit")
    ApiResponse<InspectionPackageDtos.SubmitResult> submit(@PathVariable Long id, @Valid @RequestBody InspectionPackageDtos.Submit input) { return ApiResponse.success("Inspection package submitted", service.submit(id, input), 200); }

    @GetMapping("/admin/service-requests/{id}/inspection-package")
    ApiResponse<InspectionPackageDtos.View> adminView(@PathVariable Long id) { return ApiResponse.success("Inspection package", service.adminView(id), 200); }
    @GetMapping("/technician/me/jobs/{id}/inspection-package/correction")
    ApiResponse<InspectionPackageDtos.TechnicianCorrectionView> technicianCorrection(@PathVariable Long id) { return ApiResponse.success("Inspection correction request", service.technicianCorrection(id), 200); }
    @GetMapping("/admin/service-requests/{id}/inspection-package/history")
    ApiResponse<java.util.Map<String,Object>> history(@PathVariable Long id) { return ApiResponse.success("Inspection package history", service.adminHistory(id), 200); }
    @GetMapping("/admin/service-requests/{id}/inspection-package/compare")
    ApiResponse<java.util.List<InspectionPackageDtos.Difference>> compare(@PathVariable Long id, @RequestParam Long before, @RequestParam Long after) { return ApiResponse.success("Inspection package comparison", service.compare(id, before, after), 200); }
    @PostMapping("/admin/service-requests/{id}/inspection-package/correction")
    ApiResponse<InspectionPackageDtos.View> correction(@PathVariable Long id, @Valid @RequestBody InspectionPackageDtos.Correction input) { return ApiResponse.success("Inspection correction requested", service.requestCorrection(id, input), 200); }
    @PostMapping("/technician/me/jobs/{id}/inspection-package/correction-version")
    ApiResponse<InspectionPackageDtos.View> correctionVersion(@PathVariable Long id) { return ApiResponse.success("Inspection correction version created", service.createCorrectionVersion(id), 200); }
    @PostMapping("/technician/me/jobs/{id}/inspection-package/attachments/{attachmentId}")
    ApiResponse<WorkflowDtos.AttachmentView> associateAttachment(@PathVariable Long id, @PathVariable Long attachmentId) { return ApiResponse.success("Inspection attachment associated", service.associateAttachment(id, attachmentId), 200); }
    @PostMapping(value="/technician/me/jobs/{id}/inspection-package/attachments", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    ApiResponse<WorkflowDtos.AttachmentView> uploadInspectionAttachment(@PathVariable Long id, @RequestPart("file") MultipartFile file) {
        var uploaded = engagement.upload(id, file);
        try { return ApiResponse.success("Inspection attachment uploaded", service.associateAttachment(id, uploaded.id()), 201); }
        catch (RuntimeException failure) { try { engagement.delete(id, uploaded.id()); } catch (RuntimeException ignored) { } throw failure; }
    }
}
