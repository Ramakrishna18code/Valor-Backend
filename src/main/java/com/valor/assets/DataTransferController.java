package com.valor.assets;

import com.fasterxml.jackson.databind.JsonNode;
import com.valor.response.ApiResponse;
import java.util.Arrays;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.valor.assets.DataTransferDtos.*;

@RestController
@RequestMapping("/api/v1/admin/data-transfer")
class DataTransferController {
    private final DataTransferService service;
    DataTransferController(DataTransferService service){this.service=service;}

    @GetMapping(value="/export", produces=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ExportDocument> export(@RequestParam(required=false) String entities){
        Set<String> selected=entities==null?Set.of():Set.copyOf(Arrays.asList(entities.split(",")));
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=valor-admin-data.json").body(service.export(selected));
    }

    @PostMapping("/preview")
    ApiResponse<Preview> preview(@RequestBody JsonNode document){return ApiResponse.success("Import preview",service.preview(document),200);}

    @PostMapping("/import")
    ApiResponse<ImportResult> importData(@RequestBody JsonNode document){return ApiResponse.success("Import completed",service.importCreateOnly(document),200);}
}
