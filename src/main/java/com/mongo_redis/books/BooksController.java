package com.mongo_redis.books;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.*;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import java.net.URI;


@RestController
@RequestMapping("/api/books")
public class BooksController {

    private final BookService service;
    private final BookTemplateSearchService templateSearchService;

    public BooksController(BookService service, BookTemplateSearchService templateSearchService) {
        this.service = service;
        this.templateSearchService = templateSearchService;
    }

    @PostMapping
    public ResponseEntity<BookDto> create(@Valid @RequestBody CreateBookRequestDto request) {
        Book saved = service.save(request.toEntity());
        return ResponseEntity
                .created(URI.create("/api/books/" + saved.id()))
                .body(BookDto.from(saved));
    }

    @PostMapping("/search/manual")
    public PageResponseDto<BookDto> searchManual(@Valid @RequestBody SearchBooksRequestDto req) {
        return templateSearchService.search(req);
    }

    @PostMapping("/search")
    public PageResponseDto<BookDto> search(@Valid @RequestBody SearchBooksRequestDto req) {
        return service.search(req);
    }

}
