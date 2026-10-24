package com.taef.server.ecommerce.controller;

import com.taef.server.ecommerce.dto.ProductDto;
import com.taef.server.ecommerce.service.ProductService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProductControllerTest {

    private MockMvc mockMvc;
    private List<ProductDto> productList;
    private Map<String, ProductDto> productMap;

    @BeforeEach
    void setUp() {
        productList = new ArrayList<>();
        productMap = new HashMap<>();

        ProductService stubService = new ProductService(null) {
            @Override
            public List<ProductDto> getAllProducts() {
                return productList;
            }

            @Override
            public Optional<ProductDto> getProductById(String productId) {
                return Optional.ofNullable(productMap.get(productId));
            }
        };

        ProductController controller = new ProductController(stubService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    @DisplayName("GET /api/products returns 200 OK with list of products")
    void getAllProducts_returns200AndJsonArray() throws Exception {
        ProductDto p1 = new ProductDto("PROD-KEYBOARD", "Mechanical Gaming Keyboard", "Tactile switches", new BigDecimal("89.99"), 10);
        ProductDto p2 = new ProductDto("PROD-MOUSE", "Wireless Mouse", "Optical sensor", new BigDecimal("49.99"), 10);
        productList.add(p1);
        productList.add(p2);

        mockMvc.perform(get("/api/products")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].productId", is("PROD-KEYBOARD")))
                .andExpect(jsonPath("$[0].name", is("Mechanical Gaming Keyboard")))
                .andExpect(jsonPath("$[0].price", is(89.99)))
                .andExpect(jsonPath("$[0].stockQuantity", is(10)))
                .andExpect(jsonPath("$[1].productId", is("PROD-MOUSE")));
    }

    @Test
    @DisplayName("GET /api/products/{id} returns 200 OK when product exists")
    void getProductById_found_returns200() throws Exception {
        ProductDto p1 = new ProductDto("PROD-KEYBOARD", "Mechanical Gaming Keyboard", "Tactile switches", new BigDecimal("89.99"), 10);
        productMap.put("PROD-KEYBOARD", p1);

        mockMvc.perform(get("/api/products/PROD-KEYBOARD")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.productId", is("PROD-KEYBOARD")))
                .andExpect(jsonPath("$.name", is("Mechanical Gaming Keyboard")))
                .andExpect(jsonPath("$.description", is("Tactile switches")))
                .andExpect(jsonPath("$.price", is(89.99)))
                .andExpect(jsonPath("$.stockQuantity", is(10)));
    }

    @Test
    @DisplayName("GET /api/products/{id} returns 404 NOT FOUND when product does not exist")
    void getProductById_notFound_returns404() throws Exception {
        mockMvc.perform(get("/api/products/UNKNOWN")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound());
    }
}
