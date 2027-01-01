package com.ocrservice.api;

import com.ocrservice.document.RecognitionService;
import com.ocrservice.lab.dict.LabItemDictionary;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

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
            @RequestBody RecognizeRequest body,
            @RequestAttribute(ApiAuthFilter.REQUEST_ID) String requestId,
            @RequestAttribute(ApiAuthFilter.APP_ID) String appId) {
        return ApiResponse.ok(requestId, recognitionService.recognize(body.type(), body.url(), requestId, appId));
    }

    @GetMapping("/lab-items")
    public ApiResponse<List<LabItemView>> labItems(@RequestAttribute(ApiAuthFilter.REQUEST_ID) String requestId) {
        return ApiResponse.ok(requestId, dictionary.findAll().stream()
                .map(item -> new LabItemView(item.code(), item.name(), item.specimen(), item.unit()))
                .toList());
    }

    /** url 为图片链接,可能带有签名,不输出到日志。 */
    public record RecognizeRequest(String type, String url) {
        @Override
        public String toString() {
            return "RecognizeRequest[type=" + type + "]";
        }
    }

    public record LabItemView(String code, String name, String specimen, String unit) {
    }
}
