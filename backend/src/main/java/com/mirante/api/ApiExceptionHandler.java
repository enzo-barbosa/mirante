package com.mirante.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

/** Envelope estável de erro da API: sem stacktrace, SQL, fonte ou segredo na resposta. */
@RestControllerAdvice
public class ApiExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

  @ExceptionHandler(ApiException.class)
  public ResponseEntity<ApiDtos.ErrorResponse> handleApi(ApiException exception) {
    return error(exception.status(), exception.code(), exception.getMessage());
  }

  @ExceptionHandler({
    MethodArgumentTypeMismatchException.class,
    ServletRequestBindingException.class,
    HttpMessageNotReadableException.class
  })
  public ResponseEntity<ApiDtos.ErrorResponse> handleInvalidParameter(Exception exception) {
    return error(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parâmetro inválido");
  }

  @ExceptionHandler(MaxUploadSizeExceededException.class)
  public ResponseEntity<ApiDtos.ErrorResponse> handleUploadTooLarge(
      MaxUploadSizeExceededException exception) {
    return error(
        HttpStatus.PAYLOAD_TOO_LARGE, "ZIP_TOO_LARGE", "Arquivo ZIP acima do limite");
  }

  @ExceptionHandler(MultipartException.class)
  public ResponseEntity<ApiDtos.ErrorResponse> handleMultipart(MultipartException exception) {
    return error(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Upload inválido");
  }

  @ExceptionHandler(RuntimeException.class)
  public ResponseEntity<ApiDtos.ErrorResponse> handleUnexpected(RuntimeException exception) {
    log.error("Erro interno não tratado na API ({})", exception.getClass().getSimpleName());
    return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Erro interno");
  }

  private static ResponseEntity<ApiDtos.ErrorResponse> error(
      HttpStatus status, String code, String message) {
    return ResponseEntity.status(status)
        .body(new ApiDtos.ErrorResponse(new ApiDtos.ErrorBody(code, message)));
  }
}
