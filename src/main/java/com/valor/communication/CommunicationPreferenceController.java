package com.valor.communication;
import com.valor.response.ApiResponse;import jakarta.validation.Valid;import org.springframework.web.bind.annotation.*;import static com.valor.communication.CommunicationDtos.*;
@RestController @RequestMapping("/api/v1/communication-preferences") class CommunicationPreferenceController{
 private final CommunicationService service; CommunicationPreferenceController(CommunicationService service){this.service=service;}
 @GetMapping ApiResponse<PreferenceView> get(){return ApiResponse.success("Communication preferences",service.ownPreferences(),200);}
 @PutMapping ApiResponse<PreferenceView> put(@Valid @RequestBody CustomerPreferenceRequest input){return ApiResponse.success("Communication preferences",service.ownPreferences(input),200);}
}
