package com.ocrservice.api;

import com.ocrservice.document.RecognitionService;
import com.ocrservice.lab.dict.LabItemDictionary;
import java.io.IOException;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/ocr")
public class OcrController {
    private final RecognitionService recognitionService;
    private final LabItemDictionary dictionary;

    public OcrController(RecognitionService recognitionService, LabItemDictionary dictionary) {
        this.recognitionService = recognitionService;
        this.dictionary = dictionary;
    }

    @PostMapping("/recognize")
    public ApiResponse<Object> recognize(
            @RequestParam("file") MultipartFile file,
            @RequestParam("type") String type,
            @RequestAttribute(ApiAuthFilter.REQUEST_ID) String requestId,
            @RequestAttribute(ApiAuthFilter.APP_ID) String appId) throws IOException {
        return ApiResponse.ok(requestId, recognitionService.recognize(type, file.getBytes(), requestId, appId));
    }

    @GetMapping("/lab-items")
    public ApiResponse<List<LabItemView>> labItems(@RequestAttribute(ApiAuthFilter.REQUEST_ID) String requestId) {
        return ApiResponse.ok(requestId, dictionary.findAll().stream()
                .map(item -> new LabItemView(item.code(), item.name(), item.specimen(), item.unit()))
                .toList());
    }

    public record LabItemView(String code, String name, String specimen, String unit) {
    }
}
