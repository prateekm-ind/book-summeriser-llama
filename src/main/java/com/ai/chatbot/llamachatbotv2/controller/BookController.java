package com.ai.chatbot.llamachatbotv2.controller;


import com.ai.chatbot.llamachatbotv2.dto.BookUploadResponse;
import com.ai.chatbot.llamachatbotv2.service.BookUploadService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping(path = "/api/v1/books")
public class BookController {

    private final BookUploadService bookUploadService;

    public BookController(BookUploadService bookUploadService) {
        this.bookUploadService = bookUploadService;
    }

    @PostMapping(path = "/upload" ,consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<BookUploadResponse> uploadBook(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String title,
            @RequestParam(required = false) String author) {

        BookUploadResponse response =
                bookUploadService.uploadBook(file, title, author);

        return ResponseEntity
                .accepted()
                .body(response);
    }
}

