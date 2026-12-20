package com.mirante.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.MissingServletRequestParameterException;

class ApiExceptionHandlerTest {

  private final ApiExceptionHandler handler = new ApiExceptionHandler();

  @Test
  void handlesCatalogErrorsWithStableEnvelope() {
    var response =
        handler.handleApi(
            new ApiException(HttpStatus.CONFLICT, "RUN_NOT_SUCCEEDED", "Run ainda não foi publicado"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().error().code()).isEqualTo("RUN_NOT_SUCCEEDED");
    assertThat(response.getBody().error().message()).isEqualTo("Run ainda não foi publicado");
  }

  @Test
  void mapsBindingErrorsToInvalidParameter() {
    var response =
        handler.handleInvalidParameter(
            new MissingServletRequestParameterException("key", "String"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().error().code()).isEqualTo("INVALID_PARAMETER");
    assertThat(response.getBody().error().message()).doesNotContain("key");
  }

  @Test
  void hidesUnexpectedErrorDetails() {
    var response =
        handler.handleUnexpected(new IllegalStateException("SELECT segredo FROM evidence"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().error().code()).isEqualTo("INTERNAL_ERROR");
    assertThat(response.getBody().error().message()).isEqualTo("Erro interno");
    assertThat(response.getBody().toString()).doesNotContain("SELECT").doesNotContain("segredo");
  }
}
