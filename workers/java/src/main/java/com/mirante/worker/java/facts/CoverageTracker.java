package com.mirante.worker.java.facts;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Acumula métricas de cobertura do worker em ordem estável. */
public final class CoverageTracker {

  public static final String JAVA_FILES = "java_files";
  public static final String JAVA_PARSED = "java_parsed";
  public static final String CALL_SITES = "call_sites";
  public static final String CALLS_RESOLVED = "calls_resolved";
  public static final String CALLS_INFERRED = "calls_inferred";
  public static final String CALLS_UNRESOLVED = "calls_unresolved";
  public static final String CALLS_IGNORED_LOGGING = "calls_ignored_logging";
  public static final String CALLS_AMBIGUOUS_SITES = "calls_ambiguous_sites";
  public static final String CALLS_IMPLICIT_RECEIVER = "calls_implicit_receiver";
  public static final String CALLS_PROJECT_RECEIVER = "calls_project_receiver";
  public static final String CALLS_PROJECT_RECEIVER_RESOLVED = "calls_project_receiver_resolved";
  public static final String CALLS_PROJECT_RECEIVER_INFERRED = "calls_project_receiver_inferred";
  public static final String CALLS_PROJECT_RECEIVER_UNRESOLVED = "calls_project_receiver_unresolved";
  public static final String EXTERNAL_CALLS = "external_calls";
  public static final String EXTERNAL_URLS_UNRESOLVED = "external_urls_unresolved";
  public static final String READS = "reads";
  public static final String WRITES = "writes";
  public static final String SYNTHETIC_FUNCTIONS = "synthetic_functions";

  public static final String LOMBOK_ACCESSOR = "lombok-accessor";
  public static final String RECORD_ACCESSOR = "record-accessor";
  public static final String SPRING_DATA_CRUD = "spring-data-crud";
  public static final String SPRING_DATA_QUERY_METHOD = "spring-data-query-method";
  public static final String PROJECT_RECEIVER_FALLBACK = "project-receiver-fallback";
  public static final String LOGGING_IGNORED = "logging-ignored";
  public static final String HTTP_CLIENT_PATTERN = "http-client-pattern";

  public static final List<String> HEURISTIC_IDS =
      List.of(
          LOMBOK_ACCESSOR,
          RECORD_ACCESSOR,
          SPRING_DATA_CRUD,
          PROJECT_RECEIVER_FALLBACK,
          LOGGING_IGNORED,
          HTTP_CLIENT_PATTERN);

  public static final List<String> UNRESOLVED_REASONS =
      List.of("symbol_not_found", "ambiguous", "dynamic", "unsupported");

  private final Map<String, Integer> metrics = new TreeMap<>();

  public CoverageTracker() {
    for (String metric :
        List.of(
            JAVA_FILES,
            JAVA_PARSED,
            CALL_SITES,
            CALLS_RESOLVED,
            CALLS_INFERRED,
            CALLS_UNRESOLVED,
            CALLS_IGNORED_LOGGING,
            CALLS_AMBIGUOUS_SITES,
            CALLS_IMPLICIT_RECEIVER,
            CALLS_PROJECT_RECEIVER,
            CALLS_PROJECT_RECEIVER_RESOLVED,
            CALLS_PROJECT_RECEIVER_INFERRED,
            CALLS_PROJECT_RECEIVER_UNRESOLVED,
            EXTERNAL_CALLS,
            EXTERNAL_URLS_UNRESOLVED,
            READS,
            WRITES,
            SYNTHETIC_FUNCTIONS)) {
      metrics.put(metric, 0);
    }
    for (String heuristic : HEURISTIC_IDS) {
      metrics.put("calls_by_heuristic." + heuristic, 0);
    }
    for (String reason : UNRESOLVED_REASONS) {
      metrics.put("calls_unresolved_by_reason." + reason, 0);
    }
  }

  public void increment(String metric) {
    metrics.merge(metric, 1, Integer::sum);
  }

  public int get(String metric) {
    return metrics.getOrDefault(metric, 0);
  }

  public Map<String, Integer> metrics() {
    return Collections.unmodifiableMap(new TreeMap<>(metrics));
  }
}
