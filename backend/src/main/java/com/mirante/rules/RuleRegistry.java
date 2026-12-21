package com.mirante.rules;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** Registro versionado das regras determinísticas do MVP (fonte executável do catálogo). */
public final class RuleRegistry {

  private static final List<Rule> RULES =
      List.of(
              new QueryInLoopRule(),
              new LazyAssociationInLoopRule(),
              new SequentialIndependentCallsRule(),
              new UnpaginatedCollectionEndpointRule(),
              new ExternalCallInsideTransactionRule())
          .stream()
          .sorted(Comparator.comparing(rule -> rule.metadata().id()))
          .toList();

  private RuleRegistry() {}

  public static List<Rule> rules() {
    return RULES;
  }

  public static List<RuleMetadata> metadata() {
    return RULES.stream().map(Rule::metadata).toList();
  }

  public static String rulesetVersion() {
    return rulesetVersion(RULES);
  }

  public static String rulesetVersion(List<Rule> rules) {
    String payload =
        rules.stream()
            .map(Rule::metadata)
            .sorted(Comparator.comparing(RuleMetadata::id))
            .map(metadata -> metadata.id() + "@" + metadata.version())
            .collect(Collectors.joining("\n"));
    return RuleSupport.sha256Hex(payload).substring(0, 16);
  }
}
