package com.valor.communication;

import com.valor.response.ApiResponse;
import org.springframework.web.bind.annotation.*;
import static com.valor.communication.CommunicationDtos.*;

@RestController
@RequestMapping("/api/v1/communication-history")
class CommunicationHistoryController {
    private final CommunicationService service;
    CommunicationHistoryController(CommunicationService service) { this.service = service; }
    @GetMapping ApiResponse<PageView> history(@RequestParam(required=false) CommunicationChannel channel,
            @RequestParam(required=false) CommunicationCategory category, @RequestParam(required=false) String q,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) {
        return ApiResponse.success("Communication history", service.history(channel, category, q, page, size), 200);
    }
    @GetMapping("/{id}") ApiResponse<MessageDetail> detail(@PathVariable Long id) {
        return ApiResponse.success("Communication message", service.historyDetail(id), 200);
    }
}
