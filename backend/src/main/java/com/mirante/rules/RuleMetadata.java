package com.mirante.rules;

/** Metadados versionados de uma regra determinística. */
public record RuleMetadata(String id, String slug, String version, String category) {}
