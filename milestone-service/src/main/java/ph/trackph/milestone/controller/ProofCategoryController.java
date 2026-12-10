package ph.trackph.milestone.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import ph.trackph.milestone.model.ProofCategory;
import ph.trackph.milestone.service.ProofCategoryService;
import ph.trackph.milestone.service.ProofCategoryService.CategoryView;
import ph.trackph.milestone.util.ApiResponse;
import java.util.List;

@RestController
@Tag(name = "Proof categories", description = "Labels an agency puts on each proof; ADMIN manages the list")
public class ProofCategoryController {
    private final ProofCategoryService service;

    public record CategoryRequest(String name, ProofCategory.Kind expectedKind, Boolean hidden) {}

    @GetMapping("/api/v1/proof-categories")
    @Operation(summary = "Categories an agency can pick when uploading a proof (hidden ones left out)")
    public ResponseEntity<ApiResponse<List<CategoryView>>> visible() {
        return ResponseEntity.ok(ApiResponse.success(service.findVisible()));
    }

    @GetMapping("/api/v1/admin/proof-categories")
    @Operation(summary = "Every category, hidden ones included (ADMIN only)")
    public ResponseEntity<ApiResponse<List<CategoryView>>> all() {
        return ResponseEntity.ok(ApiResponse.success(service.findAll()));
    }

    @PostMapping("/api/v1/admin/proof-categories")
    @Operation(summary = "Add a category (ADMIN only)")
    public ResponseEntity<ApiResponse<CategoryView>> create(@RequestBody CategoryRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Category added", service.create(request.name(), request.expectedKind())));
    }

    @PutMapping("/api/v1/admin/proof-categories/{id}")
    @Operation(summary = "Rename a category, change what file it expects, or hide/unhide it (ADMIN only). There is no delete.")
    public ResponseEntity<ApiResponse<CategoryView>> update(@PathVariable Long id, @RequestBody CategoryRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Category updated", service.update(id, request.name(), request.expectedKind(), request.hidden())));
    }

    public ProofCategoryController(final ProofCategoryService service) {
        this.service = service;
    }
}
