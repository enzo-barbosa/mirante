package com.mirante.worker.java.extract;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.BooleanLiteralExpr;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.SuperExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.resolution.declarations.ResolvedConstructorDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.mirante.worker.java.facts.CoverageTracker;
import com.mirante.worker.java.facts.EdgeFact;
import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.KeyFactory;
import com.mirante.worker.java.facts.NodeFact;
import com.mirante.worker.java.facts.RuleFacts;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolve chamadas do projeto com SymbolSolver + heurísticas versionadas e mede cobertura. */
final class CallResolutionAnalyzer {

  private static final Set<String> SPRING_DATA_REPOSITORIES =
      Set.of(
          "JpaRepository",
          "CrudRepository",
          "ListCrudRepository",
          "PagingAndSortingRepository");

  private static final Set<String> LOGGER_METHODS =
      Set.of(
          "getLogger",
          "trace",
          "debug",
          "info",
          "warn",
          "error",
          "isTraceEnabled",
          "isDebugEnabled",
          "isInfoEnabled",
          "isWarnEnabled",
          "isErrorEnabled");

  private static final Set<String> LOGGER_TYPE_SIMPLE = Set.of("Logger", "Log");

  private static final Set<String> LOGGING_ANNOTATIONS =
      Set.of("Slf4j", "Log4j2", "CommonsLog", "JBossLog");

  private static final Set<String> CLIENT_VERBS =
      Set.of("get", "post", "put", "delete", "patch", "head", "options");

  private static final Set<String> HTTP_METHODS =
      Set.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS", "TRACE");

  private static final Map<String, String> REST_TEMPLATE_METHODS = new LinkedHashMap<>();

  static {
    REST_TEMPLATE_METHODS.put("getForObject", "GET");
    REST_TEMPLATE_METHODS.put("getForEntity", "GET");
    REST_TEMPLATE_METHODS.put("headForHeaders", "HEAD");
    REST_TEMPLATE_METHODS.put("postForObject", "POST");
    REST_TEMPLATE_METHODS.put("postForEntity", "POST");
    REST_TEMPLATE_METHODS.put("postForLocation", "POST");
    REST_TEMPLATE_METHODS.put("put", "PUT");
    REST_TEMPLATE_METHODS.put("delete", "DELETE");
    REST_TEMPLATE_METHODS.put("patchForObject", "PATCH");
    REST_TEMPLATE_METHODS.put("optionsForAllow", "OPTIONS");
    REST_TEMPLATE_METHODS.put("exchange", "EXCHANGE");
  }

  private enum ParamKind {
    NONE,
    ENTITY,
    ID,
    ITERABLE_ENTITY,
    ITERABLE_ID
  }

  private record CrudSpec(
      String name, int arity, ParamKind paramKind, String kind, String operation) {}

  private static final List<CrudSpec> CRUD_SPECS =
      List.of(
          new CrudSpec("count", 0, ParamKind.NONE, "reads", "select"),
          new CrudSpec("delete", 1, ParamKind.ENTITY, "writes", "delete"),
          new CrudSpec("deleteAll", 0, ParamKind.NONE, "writes", "delete"),
          new CrudSpec("deleteAll", 1, ParamKind.ITERABLE_ENTITY, "writes", "delete"),
          new CrudSpec("deleteAllById", 1, ParamKind.ITERABLE_ID, "writes", "delete"),
          new CrudSpec("deleteAllByIdInBatch", 1, ParamKind.ITERABLE_ID, "writes", "delete"),
          new CrudSpec("deleteAllInBatch", 0, ParamKind.NONE, "writes", "delete"),
          new CrudSpec("deleteById", 1, ParamKind.ID, "writes", "delete"),
          new CrudSpec("deleteInBatch", 1, ParamKind.ITERABLE_ENTITY, "writes", "delete"),
          new CrudSpec("existsById", 1, ParamKind.ID, "reads", "select"),
          new CrudSpec("findAll", 0, ParamKind.NONE, "reads", "select"),
          new CrudSpec("findAllById", 1, ParamKind.ITERABLE_ID, "reads", "select"),
          new CrudSpec("findById", 1, ParamKind.ID, "reads", "select"),
          new CrudSpec("getById", 1, ParamKind.ID, "reads", "select"),
          new CrudSpec("getOne", 1, ParamKind.ID, "reads", "select"),
          new CrudSpec("getReferenceById", 1, ParamKind.ID, "reads", "select"),
          new CrudSpec("save", 1, ParamKind.ENTITY, "writes", "any"),
          new CrudSpec("saveAll", 1, ParamKind.ITERABLE_ENTITY, "writes", "any"),
          new CrudSpec("saveAllAndFlush", 1, ParamKind.ITERABLE_ENTITY, "writes", "any"),
          new CrudSpec("saveAndFlush", 1, ParamKind.ENTITY, "writes", "any"));

  private static final Set<String> LOMBOK_TYPE_GETTER = Set.of("Getter", "Data", "Value");
  private static final Set<String> LOMBOK_TYPE_SETTER = Set.of("Setter", "Data");

  private record RepositoryInfo(
      String repoFqn,
      String entityFqn,
      String entitySimple,
      String idType,
      String superTypeSimple,
      String relativePath,
      Node location) {}

  private record ClientBase(String baseUrl, List<Evidence> configEvidence) {}

  private record ExternalOutcome(
      boolean resolved,
      String client,
      String httpMethod,
      ExternalUrls.ParsedUrl url,
      boolean urlFailure,
      String diagnosticCode,
      String diagnosticReason,
      String safeHint,
      List<Evidence> extraEvidence) {}

  private final ProjectModel model;
  private final FactCollector collector;
  private final CoverageTracker tracker;
  private final JavaStringResolver stringResolver;
  private final Map<String, RepositoryInfo> repositories = new TreeMap<>();
  private final Set<String> reportedMissingTables = new TreeSet<>();
  private final Map<String, ClientBase> clientBases = new TreeMap<>();
  private final Map<String, Integer> callSiteOrderCounters = new TreeMap<>();
  private final IdentityHashMap<Node, Integer> callSiteOrders = new IdentityHashMap<>();

  private CallResolutionAnalyzer(
      ProjectModel model,
      Map<String, ConfigAllowlistReader.ConfigValue> config,
      FactCollector collector,
      CoverageTracker tracker) {
    this.model = model;
    this.collector = collector;
    this.tracker = tracker;
    this.stringResolver = new JavaStringResolver(model, config);
  }

  static void run(
      ProjectModel model,
      Map<String, ConfigAllowlistReader.ConfigValue> config,
      FactCollector collector,
      CoverageTracker tracker) {
    CallResolutionAnalyzer analyzer = new CallResolutionAnalyzer(model, config, collector, tracker);
    analyzer.discoverRepositories();
    analyzer.emitDeclaredRepositoryQueries();
    analyzer.discoverClientBases();
    analyzer.emitCalls();
  }

  // ---------------------------------------------------------------- repositórios Spring Data

  private void discoverRepositories() {
    for (TypeIndex.TypeInfo type : model.index.all()) {
      if (!(type.declaration() instanceof ClassOrInterfaceDeclaration cid) || !cid.isInterface()) {
        continue;
      }
      for (ClassOrInterfaceType extended : cid.getExtendedTypes()) {
        String superType = rawTypeSimpleName(extended);
        if (!SPRING_DATA_REPOSITORIES.contains(superType)) continue;
        int argCount =
            extended.getTypeArguments().map(com.github.javaparser.ast.NodeList::size).orElse(0);
        if (argCount < 2) {
          emitRepositoryEntityUnresolved(type, extended, superType, "<ausente>");
          break;
        }
        Type entityType = extended.getTypeArguments().get().get(0);
        Type idType = extended.getTypeArguments().get().get(1);
        Optional<String> entityFqn = resolveEntityType(type, entityType);
        if (entityFqn.isEmpty()) {
          emitRepositoryEntityUnresolved(
              type, extended, superType, TextSafety.sanitize(entityType.asString(), 80));
          break;
        }
        TypeIndex.TypeInfo entityInfo = model.index.find(entityFqn.get()).orElse(null);
        if (entityInfo == null) {
          emitRepositoryEntityUnresolved(type, extended, superType, "<não encontrado>");
          break;
        }
        String idText = TextSafety.sanitize(idType.asString(), 80);
        repositories.put(
            type.fqn(),
            new RepositoryInfo(
                type.fqn(),
                entityInfo.fqn(),
                entityInfo.simpleName(),
                idText.isBlank() ? "Object" : idText,
                superType,
                type.relativePath(),
                extended));
        break;
      }
    }
  }

  private Optional<String> resolveEntityType(TypeIndex.TypeInfo repoType, Type entityType) {
    if (entityType instanceof ClassOrInterfaceType cit) {
      TypeIndex.Resolution resolution = model.index.resolve(cit, repoType);
      if (resolution instanceof TypeIndex.Resolved resolved) {
        return Optional.of(resolved.fqn());
      }
    }
    return Optional.empty();
  }

  private void emitRepositoryEntityUnresolved(
      TypeIndex.TypeInfo repoType, Node location, String superType, String entityText) {
    Map<String, Object> details = new TreeMap<>();
    details.put("repo", repoType.fqn());
    details.put("supertype", superType);
    details.put("entityType", entityText);
    diagnostic(
        "REPOSITORY_ENTITY_UNRESOLVED",
        "Entidade genérica de repositório Spring Data não resolvida; CRUD herdado não modelado",
        repoType,
        location,
        details);
  }

  private void emitDeclaredRepositoryQueries() {
    for (RepositoryInfo repo : repositories.values()) {
      Optional<TypeIndex.TypeInfo> repoTypeOpt = model.index.find(repo.repoFqn());
      if (repoTypeOpt.isEmpty()) continue;
      TypeIndex.TypeInfo repoType = repoTypeOpt.get();
      for (BodyDeclaration<?> member : repoType.declaration().getMembers()) {
        if (!(member instanceof MethodDeclaration method)) continue;
        Optional<ProjectModel.FunctionEntry> functionOpt = model.functionByAst(method);
        if (functionOpt.isEmpty()) continue;
        Optional<AnnotationExpr> queryAnnotation =
            AnnotationSupport.find(method.getAnnotations(), "Query");
        boolean derived = derivedQueryName(method.getNameAsString());
        emitRepositoryQueryFact(repoType, functionOpt.get(), method, queryAnnotation);
        if (queryAnnotation.isEmpty() && !derived) continue;
        emitRepositoryQuery(repo, repoType, functionOpt.get(), method, queryAnnotation, derived);
      }
    }
  }

  private static final List<String> PAGINATION_ORDER =
      List.of("pageable", "sort", "page", "slice", "limit", "first", "top");

  private void emitRepositoryQueryFact(
      TypeIndex.TypeInfo repoType,
      ProjectModel.FunctionEntry function,
      MethodDeclaration method,
      Optional<AnnotationExpr> queryAnnotation) {
    TreeSet<String> found = new TreeSet<>();
    for (Parameter parameter : method.getParameters()) {
      String simple = JavaAstSupport.simpleTypeName(parameter.getType());
      switch (simple) {
        case "Pageable", "PageRequest" -> found.add("pageable");
        case "Sort" -> found.add("sort");
        case "Limit" -> found.add("limit");
        default -> {
          // não é parâmetro de paginação/ordenação
        }
      }
    }
    String returnSimple = JavaAstSupport.simpleTypeName(method.getType());
    if (returnSimple.equals("Page")) found.add("page");
    if (returnSimple.equals("Slice")) found.add("slice");
    String name = method.getNameAsString();
    if (name.contains("Top")) found.add("top");
    if (name.contains("First")) found.add("first");
    boolean joinFetch = false;
    if (queryAnnotation.isPresent()) {
      AnnotationSupport.LiteralStrings literals =
          AnnotationSupport.literalStrings(queryAnnotation.get(), "value");
      for (String value : literals.values()) {
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        if (lower.matches("(?s).*\\bjoin\\s+fetch\\b.*")) joinFetch = true;
        if (lower.matches("(?s).*\\blimit\\b.*")) found.add("limit");
        if (lower.matches("(?s).*\\bfetch\\s+first\\b.*")) found.add("first");
        if (lower.matches("(?s).*\\btop\\s+\\d+\\b.*")) found.add("top");
      }
    }
    List<String> paginationKinds =
        PAGINATION_ORDER.stream().filter(found::contains).toList();
    boolean entityGraph = AnnotationSupport.has(method.getAnnotations(), "EntityGraph");
    collector.addRuleRepositoryQuery(
        new RuleFacts.RepositoryQueryFact(
            function.key(),
            paginationKinds,
            joinFetch,
            entityGraph,
            SourceEvidence.at(repoType.relativePath(), method)));
  }

  private void emitRepositoryQuery(
      RepositoryInfo repo,
      TypeIndex.TypeInfo repoType,
      ProjectModel.FunctionEntry function,
      MethodDeclaration method,
      Optional<AnnotationExpr> queryAnnotation,
      boolean derived) {
    String kind;
    String operation;
    String via;
    Evidence evidence;
    if (queryAnnotation.isPresent()) {
      AnnotationExpr annotation = queryAnnotation.get();
      AnnotationSupport.LiteralStrings literals =
          AnnotationSupport.literalStrings(annotation, "value");
      if (!literals.unresolvedHints().isEmpty() || literals.values().isEmpty()) {
        emitQueryDiagnostic(
            repo,
            repoType,
            method,
            annotation,
            "query não literal",
            literals.unresolvedHints());
        return;
      }
      boolean modifying = AnnotationSupport.has(method.getAnnotations(), "Modifying");
      String sqlOperation = queryOperation(literals.values().get(0));
      if (modifying) {
        kind = "writes";
        operation = sqlOperation.equals("none") ? "any" : sqlOperation;
        if (operation.equals("select")) operation = "any";
      } else if (sqlOperation.equals("insert")
          || sqlOperation.equals("update")
          || sqlOperation.equals("delete")) {
        kind = "writes";
        operation = sqlOperation;
      } else if (sqlOperation.equals("select")) {
        kind = "reads";
        operation = "select";
      } else {
        kind = "reads";
        operation = "any";
      }
      Optional<Boolean> nativeValue = booleanAttribute(annotation, "nativeQuery");
      if (nativeValue.isEmpty()) {
        emitQueryDiagnostic(
            repo,
            repoType,
            method,
            annotation,
            "atributo nativeQuery não literal",
            List.of("nativeQuery"));
        return;
      }
      via = nativeValue.get() ? "native" : "query";
      evidence = SourceEvidence.at(repoType.relativePath(), annotation);
    } else {
      String name = method.getNameAsString();
      if (name.startsWith("delete") || name.startsWith("remove")) {
        kind = "writes";
        operation = "delete";
      } else {
        kind = "reads";
        operation = "select";
      }
      via = "derived_query";
      evidence = SourceEvidence.at(repoType.relativePath(), method);
    }
    Optional<String> table = tableFor(repo, repoType);
    if (table.isEmpty()) return;
    addDataAccess(
        function.key(),
        table.get(),
        kind,
        operation,
        via,
        "inferred",
        "medium",
        CoverageTracker.SPRING_DATA_QUERY_METHOD,
        "1",
        evidence);
  }

  private void emitQueryDiagnostic(
      RepositoryInfo repo,
      TypeIndex.TypeInfo repoType,
      MethodDeclaration method,
      Node location,
      String reason,
      List<String> hints) {
    Map<String, Object> details = new TreeMap<>();
    details.put("repo", repo.repoFqn());
    details.put("method", method.getNameAsString());
    details.put("reason", reason);
    if (!hints.isEmpty()) details.put("hints", hints);
    diagnostic(
        "REPOSITORY_QUERY_UNRESOLVED",
        "Query/derived query de repositório não resolvida; reads/writes não emitidos",
        repoType,
        location,
        details);
  }

  private static boolean derivedQueryName(String name) {
    for (String prefix :
        List.of("find", "read", "get", "query", "search", "stream", "exists", "count", "delete", "remove")) {
      if (name.startsWith(prefix) && name.length() > prefix.length() && name.contains("By")) {
        return true;
      }
    }
    return false;
  }

  private static String queryOperation(String query) {
    if (query == null) return "none";
    int index = 0;
    int length = query.length();
    while (index < length) {
      while (index < length && Character.isWhitespace(query.charAt(index))) index++;
      if (query.startsWith("/*", index)) {
        int end = query.indexOf("*/", index + 2);
        if (end < 0) return "none";
        index = end + 2;
        continue;
      }
      if (query.startsWith("--", index)) {
        int newline = query.indexOf('\n', index + 2);
        if (newline < 0) return "none";
        index = newline + 1;
        continue;
      }
      break;
    }
    int start = index;
    while (index < length && Character.isLetter(query.charAt(index))) index++;
    String word = query.substring(start, index).toUpperCase(java.util.Locale.ROOT);
    return switch (word) {
      case "SELECT", "FROM", "WITH" -> "select";
      case "INSERT" -> "insert";
      case "UPDATE" -> "update";
      case "DELETE" -> "delete";
      default -> "none";
    };
  }

  private Optional<Boolean> booleanAttribute(AnnotationExpr annotation, String name) {
    List<Expression> expressions = AnnotationSupport.attributeExpressions(annotation, name);
    if (expressions.isEmpty()) return Optional.of(false);
    if (expressions.size() == 1 && expressions.get(0) instanceof BooleanLiteralExpr literal) {
      return Optional.of(literal.getValue());
    }
    return Optional.empty();
  }

  private Optional<String> tableFor(RepositoryInfo repo, TypeIndex.TypeInfo repoType) {
    String tableKey = model.entityTable(repo.entityFqn());
    if (tableKey != null) return Optional.of(tableKey);
    if (reportedMissingTables.add(repo.repoFqn())) {
      Map<String, Object> details = new TreeMap<>();
      details.put("repo", repo.repoFqn());
      details.put("entity", repo.entityFqn());
      diagnostic(
          "REPOSITORY_TABLE_UNRESOLVED",
          "Entidade do repositório sem tabela mapeada; reads/writes não emitidos",
          repoType,
          repo.location(),
          details);
    }
    return Optional.empty();
  }

  private void addDataAccess(
      String fromKey,
      String tableKey,
      String kind,
      String operation,
      String via,
      String derivation,
      String confidence,
      String heuristicId,
      String heuristicVersion,
      Evidence evidence) {
    Map<String, Object> attributes = new TreeMap<>();
    attributes.put("operation", operation);
    attributes.put("via", via);
    String edgeKey = KeyFactory.edgeKey(kind, fromKey, tableKey, "");
    collector.addEdge(
        new EdgeFact(
            edgeKey,
            kind,
            fromKey,
            tableKey,
            "",
            derivation,
            confidence,
            heuristicId,
            heuristicVersion,
            attributes,
            List.of(evidence)));
    tracker.increment(kind);
  }

  // ---------------------------------------------------------------- clientes HTTP / bases

  private void discoverClientBases() {
    for (TypeIndex.TypeInfo type : model.index.all()) {
      for (BodyDeclaration<?> member : type.declaration().getMembers()) {
        if (!(member instanceof FieldDeclaration field)) continue;
        for (VariableDeclarator variable : field.getVariables()) {
          String simple = JavaAstSupport.simpleTypeName(variable.getType());
          if (!simple.equals("RestClient") && !simple.equals("WebClient")) continue;
          Optional<Expression> initializer = variable.getInitializer();
          if (initializer.isEmpty()) continue;
          Optional<ClientBase> base = findClientBase(initializer.get(), type, null);
          base.ifPresent(value -> clientBases.put(type.fqn() + "|" + variable.getNameAsString(), value));
        }
      }
    }
  }

  private Optional<ClientBase> findClientBase(
      Expression initializer, TypeIndex.TypeInfo contextType, Node callable) {
    List<MethodCallExpr> calls = new ArrayList<>(initializer.findAll(MethodCallExpr.class));
    calls.sort(
        Comparator.comparingInt((MethodCallExpr c) -> rangeLine(c, true))
            .thenComparingInt(c -> rangeCol(c, true)));
    for (MethodCallExpr call : calls) {
      String name = call.getNameAsString();
      if ((name.equals("baseUrl") || name.equals("create")) && call.getArguments().size() == 1) {
        JavaStringResolver.ResolvedString resolved =
            stringResolver.resolve(call.getArgument(0), contextType, callable);
        if (resolved.value() != null && resolved.value().startsWith("${")) {
          resolved = stringResolver.resolvePlaceholderLiteral(resolved.value());
        }
        if (resolved.value() != null) {
          return Optional.of(new ClientBase(resolved.value(), resolved.configEvidence()));
        }
      }
    }
    return Optional.empty();
  }

  // ---------------------------------------------------------------- chamadas

  private void emitCalls() {
    for (TypeIndex.TypeInfo type : model.index.all()) {
      for (BodyDeclaration<?> member : type.declaration().getMembers()) {
        Optional<ProjectModel.FunctionEntry> callerOpt = model.functionByAst(member);
        if (callerOpt.isEmpty()) continue;
        ProjectModel.FunctionEntry caller = callerOpt.get();
        List<Node> calls = new ArrayList<>();
        for (MethodCallExpr call : member.findAll(MethodCallExpr.class)) {
          if (!insideNestedType(call, member)) calls.add(call);
        }
        for (ObjectCreationExpr creation : member.findAll(ObjectCreationExpr.class)) {
          if (!insideNestedType(creation, member)) calls.add(creation);
        }
        calls.sort(
            Comparator.comparingInt((Node n) -> rangeLine(n, true))
                .thenComparingInt(n -> rangeCol(n, true))
                .thenComparingInt((Node n) -> -rangeLine(n, false))
                .thenComparingInt(n -> -rangeCol(n, false))
                .thenComparingInt(n -> n instanceof MethodCallExpr ? 0 : 1));
        Set<MethodCallExpr> consumed =
            Collections.newSetFromMap(new IdentityHashMap<MethodCallExpr, Boolean>());
        for (Node node : calls) {
          if (node instanceof MethodCallExpr call) {
            if (consumed.contains(call)) continue;
            processMethodCall(call, type, member, caller, consumed);
          } else if (node instanceof ObjectCreationExpr creation) {
            processCreation(creation, type, member, caller);
          }
        }
      }
    }
  }

  private boolean insideNestedType(Node node, Node member) {
    Optional<Node> parent = node.getParentNode();
    while (parent.isPresent() && parent.get() != member) {
      if (parent.get() instanceof TypeDeclaration<?>) return true;
      parent = parent.get().getParentNode();
    }
    return false;
  }

  private void processMethodCall(
      MethodCallExpr call,
      TypeIndex.TypeInfo callerType,
      Node callable,
      ProjectModel.FunctionEntry caller,
      Set<MethodCallExpr> consumed) {
    Evidence evidence = SourceEvidence.at(callerType.relativePath(), call);
    if (isImplicitReceiver(call)) tracker.increment(CoverageTracker.CALLS_IMPLICIT_RECEIVER);
    JavaAstSupport.ReceiverType receiver = receiverType(call.getScope().orElse(null), callerType, callable);
    if (receiver.isProject() && model.annotationsOf(receiver.projectFqn()).contains("FeignClient")) {
      handleFeignCall(call, callerType, callable, caller, receiver, evidence);
      return;
    }

    Optional<ProjectModel.FunctionEntry> direct = resolveDirectMethod(call, callerType);
    if (direct.isPresent()) {
      tracker.increment(CoverageTracker.CALL_SITES);
      tracker.increment(CoverageTracker.CALLS_RESOLVED);
      countProjectResolved();
      addCallsEdge(caller, call, direct.get(), "resolved", null, null, null, evidence);
      return;
    }

    if (isLoggingCall(call, receiver, callerType)) {
      tracker.increment(CoverageTracker.CALL_SITES);
      tracker.increment(CoverageTracker.CALLS_IGNORED_LOGGING);
      tracker.increment("calls_by_heuristic." + CoverageTracker.LOGGING_IGNORED);
      return;
    }

    if (receiver.isProject()) {
      List<ProjectModel.FunctionEntry> candidates =
          fallbackCandidates(receiver.projectFqn(), call.getNameAsString(), call.getArguments().size());
      if (!candidates.isEmpty()) {
        emitFallbackCall(callerType, call, caller, candidates, "call", call.getNameAsString(), evidence);
        return;
      }
    }

    if (receiver.isProject() && repositories.containsKey(receiver.projectFqn())) {
      Optional<ProjectModel.FunctionEntry> crud =
          springDataCrud(receiver.projectFqn(), call.getNameAsString(), call.getArguments().size(), callerType);
      if (crud.isPresent()) {
        countProjectInferred(CoverageTracker.SPRING_DATA_CRUD);
        addCallsEdge(
            caller,
            call,
            crud.get(),
            "inferred",
            "high",
            CoverageTracker.SPRING_DATA_CRUD,
            "1",
            evidence);
        return;
      }
    }

    if (receiver.isProject()) {
      Optional<ProjectModel.FunctionEntry> recordAccessor =
          recordAccessor(receiver.projectFqn(), call.getNameAsString(), call.getArguments().size());
      if (recordAccessor.isPresent()) {
        countProjectInferred(CoverageTracker.RECORD_ACCESSOR);
        addCallsEdge(
            caller,
            call,
            recordAccessor.get(),
            "inferred",
            "high",
            CoverageTracker.RECORD_ACCESSOR,
            "1",
            evidence);
        return;
      }
      Optional<ProjectModel.FunctionEntry> accessor =
          lombokAccessor(receiver.projectFqn(), call.getNameAsString(), call.getArguments().size());
      if (accessor.isPresent()) {
        countProjectInferred(CoverageTracker.LOMBOK_ACCESSOR);
        addCallsEdge(
            caller,
            call,
            accessor.get(),
            "inferred",
            "high",
            CoverageTracker.LOMBOK_ACCESSOR,
            "1",
            evidence);
        return;
      }
    }

    Optional<ExternalOutcome> external =
        detectExternalCall(call, callerType, callable, receiver, consumed);
    if (external.isPresent()) {
      handleExternal(call, callerType, caller, external.get(), evidence);
      return;
    }

    emitUnresolvedMethodCall(call, callerType, caller, receiver, evidence);
  }

  private void processCreation(
      ObjectCreationExpr creation,
      TypeIndex.TypeInfo callerType,
      Node callable,
      ProjectModel.FunctionEntry caller) {
    if (creation.getAnonymousClassBody().isPresent()) return;
    ClassOrInterfaceType typeAst = creation.getType();
    TypeIndex.Resolution resolution = model.index.resolve(typeAst, callerType);
    if (!(resolution instanceof TypeIndex.Resolved resolved)) return; // construções externas não contam
    String ownerFqn = resolved.fqn();
    List<ProjectModel.FunctionEntry> constructors = model.constructors(ownerFqn);
    if (constructors.isEmpty()) return; // construtor implícito não modelado
    Evidence evidence = SourceEvidence.at(callerType.relativePath(), creation);
    Optional<ProjectModel.FunctionEntry> direct = resolveDirectConstructor(creation, ownerFqn);
    if (direct.isPresent()) {
      tracker.increment(CoverageTracker.CALL_SITES);
      tracker.increment(CoverageTracker.CALLS_RESOLVED);
      countProjectResolved();
      addCallsEdge(caller, creation, direct.get(), "resolved", null, null, null, evidence);
      return;
    }
    List<ProjectModel.FunctionEntry> candidates = new ArrayList<>();
    for (ProjectModel.FunctionEntry constructor : constructors) {
      if (matchesArity(constructor, creation.getArguments().size())) candidates.add(constructor);
    }
    candidates.sort(Comparator.comparing(ProjectModel.FunctionEntry::key));
    if (!candidates.isEmpty()) {
      emitFallbackCall(
          callerType, creation, caller, candidates, "constructor", "<init>", evidence);
      return;
    }
    String simple = model.index.find(ownerFqn).map(TypeIndex.TypeInfo::simpleName).orElse(typeAst.getNameAsString());
    String reason = "symbol_not_found";
    String identity = ownerFqn + "#<init>/" + creation.getArguments().size();
    emitUnresolved(
        callerType,
        caller,
        creation,
        evidence,
        "new " + simple,
        new String[] {reason, "new " + simple + "/" + creation.getArguments().size(), identity},
        true);
  }

  // ---------------------------------------------------------------- emissão de relações

  private void addCallsEdge(
      ProjectModel.FunctionEntry caller,
      Node location,
      ProjectModel.FunctionEntry target,
      String derivation,
      String confidence,
      String heuristicId,
      String heuristicVersion,
      Evidence evidence) {
    Map<String, Object> attributes = new TreeMap<>();
    attributes.put("mode", target.async() ? "async" : "sync");
    attributes.put("dispatch", dispatchFor(target));
    String edgeKey = KeyFactory.edgeKey("calls", caller.key(), target.key(), "");
    collector.addEdge(
        new EdgeFact(
            edgeKey,
            "calls",
            caller.key(),
            target.key(),
            "",
            derivation,
            confidence,
            heuristicId,
            heuristicVersion,
            attributes,
            List.of(evidence)));
    recordRuleCallSite(
        caller,
        location,
        evidence.path(),
        target.key(),
        "calls",
        derivation,
        confidence,
        heuristicId,
        heuristicVersion);
  }

  private int callSiteOrder(ProjectModel.FunctionEntry caller, Node location) {
    Integer existing = callSiteOrders.get(location);
    if (existing != null) return existing;
    int order = callSiteOrderCounters.getOrDefault(caller.key(), 0);
    callSiteOrderCounters.put(caller.key(), order + 1);
    callSiteOrders.put(location, order);
    return order;
  }

  private void recordRuleCallSite(
      ProjectModel.FunctionEntry caller,
      Node location,
      String relativePath,
      String targetKey,
      String edgeKind,
      String derivation,
      String confidence,
      String heuristicId,
      String heuristicVersion) {
    if (location == null) return;
    int order = callSiteOrder(caller, location);
    collector.addRuleCallSite(
        RuleFactSupport.callSiteFact(
            caller,
            relativePath,
            location,
            targetKey,
            edgeKind,
            derivation,
            confidence,
            heuristicId,
            heuristicVersion,
            order,
            collector));
  }

  private String dispatchFor(ProjectModel.FunctionEntry target) {
    if (CoverageTracker.SPRING_DATA_CRUD.equals(target.heuristicId())) return "proxy";
    return model.isInterface(target.ownerFqn()) ? "interface" : "direct";
  }

  private void emitFallbackCall(
      TypeIndex.TypeInfo callerType,
      Node location,
      ProjectModel.FunctionEntry caller,
      List<ProjectModel.FunctionEntry> candidates,
      String kind,
      String methodName,
      Evidence evidence) {
    tracker.increment(CoverageTracker.CALL_SITES);
    tracker.increment(CoverageTracker.CALLS_INFERRED);
    tracker.increment("calls_by_heuristic." + CoverageTracker.PROJECT_RECEIVER_FALLBACK);
    tracker.increment(CoverageTracker.CALLS_PROJECT_RECEIVER);
    tracker.increment(CoverageTracker.CALLS_PROJECT_RECEIVER_INFERRED);
    if (candidates.size() == 1) {
      addCallsEdge(
          caller,
          location,
          candidates.get(0),
          "inferred",
          "medium",
          CoverageTracker.PROJECT_RECEIVER_FALLBACK,
          "1",
          evidence);
      return;
    }
    tracker.increment(CoverageTracker.CALLS_AMBIGUOUS_SITES);
    for (ProjectModel.FunctionEntry candidate : candidates) {
      addCallsEdge(
          caller,
          location,
          candidate,
          "inferred",
          "low",
          CoverageTracker.PROJECT_RECEIVER_FALLBACK,
          "1",
          evidence);
    }
    Map<String, Object> details = new TreeMap<>();
    details.put("caller", caller.key());
    details.put("kind", kind);
    details.put("method", methodName);
    details.put("arity", candidateArityLabel(location));
    List<String> keys = new ArrayList<>();
    for (ProjectModel.FunctionEntry candidate : candidates) keys.add(candidate.key());
    details.put("candidates", keys);
    diagnostic(
        "CALL_AMBIGUOUS",
        "Chamada com múltiplos candidatos do projeto; uma relação inferred por candidato",
        callerType,
        location,
        details);
  }

  private static int candidateArityLabel(Node location) {
    if (location instanceof MethodCallExpr call) return call.getArguments().size();
    if (location instanceof ObjectCreationExpr creation) return creation.getArguments().size();
    return -1;
  }

  private void emitUnresolvedMethodCall(
      MethodCallExpr call,
      TypeIndex.TypeInfo callerType,
      ProjectModel.FunctionEntry caller,
      JavaAstSupport.ReceiverType receiver,
      Evidence evidence) {
    String reason = receiver.simpleName().isBlank() ? "dynamic" : "symbol_not_found";
    String receiverIdentity =
        receiver.isProject()
            ? receiver.projectFqn()
            : (receiver.identity().isBlank() ? "dynamic" : receiver.identity());
    String identity =
        receiverIdentity + "#" + call.getNameAsString() + "/" + call.getArguments().size();
    String hint =
        (receiverIdentity + "." + call.getNameAsString() + "/" + call.getArguments().size());
    emitUnresolved(
        callerType,
        caller,
        call,
        evidence,
        call.getNameAsString(),
        new String[] {reason, hint, identity},
        receiver.isProject());
  }

  private void emitUnresolved(
      TypeIndex.TypeInfo callerType,
      ProjectModel.FunctionEntry caller,
      Node location,
      Evidence evidence,
      String name,
      String[] reasonHintIdentity,
      boolean projectReceiver) {
    String reason = reasonHintIdentity[0];
    String hint = TextSafety.sanitize(reasonHintIdentity[1], 200);
    String identity = reasonHintIdentity[2];
    String key = KeyFactory.unresolvedKey("java", reason, identity);
    UnresolvedSupport.ensure(
        callerType,
        key,
        name,
        identity.startsWith("dynamic") ? null : identity,
        reason,
        hint,
        "function",
        evidence,
        collector);
    Map<String, Object> attributes = new TreeMap<>();
    attributes.put("mode", "sync");
    String edgeKey = KeyFactory.edgeKey("calls", caller.key(), key, "");
    collector.addEdge(
        new EdgeFact(
            edgeKey,
            "calls",
            caller.key(),
            key,
            "",
            "direct",
            null,
            null,
            null,
            attributes,
            List.of(evidence)));
    recordRuleCallSite(
        caller,
        location,
        evidence.path(),
        key,
        "calls",
        "direct",
        null,
        null,
        null);
    tracker.increment(CoverageTracker.CALL_SITES);
    tracker.increment(CoverageTracker.CALLS_UNRESOLVED);
    tracker.increment("calls_unresolved_by_reason." + reason);
    if (projectReceiver) {
      tracker.increment(CoverageTracker.CALLS_PROJECT_RECEIVER);
      tracker.increment(CoverageTracker.CALLS_PROJECT_RECEIVER_UNRESOLVED);
    }
  }

  private void countProjectResolved() {
    tracker.increment(CoverageTracker.CALLS_PROJECT_RECEIVER);
    tracker.increment(CoverageTracker.CALLS_PROJECT_RECEIVER_RESOLVED);
  }

  private void countProjectInferred(String heuristicId) {
    tracker.increment(CoverageTracker.CALL_SITES);
    tracker.increment(CoverageTracker.CALLS_INFERRED);
    tracker.increment("calls_by_heuristic." + heuristicId);
    tracker.increment(CoverageTracker.CALLS_PROJECT_RECEIVER);
    tracker.increment(CoverageTracker.CALLS_PROJECT_RECEIVER_INFERRED);
  }

  private static boolean isImplicitReceiver(MethodCallExpr call) {
    if (call.getScope().isEmpty()) return true;
    Expression scope = JavaAstSupport.unwrap(call.getScope().get());
    return scope instanceof ThisExpr || scope instanceof SuperExpr;
  }

  // ---------------------------------------------------------------- resolução direta / fallback

  private Optional<ProjectModel.FunctionEntry> resolveDirectMethod(
      MethodCallExpr call, TypeIndex.TypeInfo callerType) {
    try {
      ResolvedMethodDeclaration resolved = call.resolve();
      Optional<ProjectModel.FunctionEntry> byAst =
          resolved.toAst().flatMap(model::functionByAst);
      if (byAst.isPresent()) return byAst;
      String ownerFqn = resolved.declaringType().getQualifiedName();
      if (model.index.find(ownerFqn).isEmpty()) return Optional.empty();
      List<String> resolvedParams = new ArrayList<>();
      for (int i = 0; i < resolved.getNumberOfParams(); i++) {
        resolvedParams.add(resolved.getParam(i).getType().describe());
      }
      List<ProjectModel.FunctionEntry> candidates = model.methods(ownerFqn, call.getNameAsString());
      List<ProjectModel.FunctionEntry> matches = new ArrayList<>();
      for (ProjectModel.FunctionEntry candidate : candidates) {
        if (matchesArity(candidate, call.getArguments().size())
            && paramsMatch(candidate.parameterTypes(), resolvedParams)) {
          matches.add(candidate);
        }
      }
      return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private Optional<ProjectModel.FunctionEntry> resolveDirectConstructor(
      ObjectCreationExpr creation, String ownerFqn) {
    try {
      ResolvedConstructorDeclaration resolved = creation.resolve();
      Optional<ProjectModel.FunctionEntry> byAst =
          resolved.toAst().flatMap(model::functionByAst);
      if (byAst.isPresent()) return byAst;
      List<String> resolvedParams = new ArrayList<>();
      for (int i = 0; i < resolved.getNumberOfParams(); i++) {
        resolvedParams.add(resolved.getParam(i).getType().describe());
      }
      List<ProjectModel.FunctionEntry> matches = new ArrayList<>();
      for (ProjectModel.FunctionEntry candidate : model.constructors(ownerFqn)) {
        if (matchesArity(candidate, creation.getArguments().size())
            && paramsMatch(candidate.parameterTypes(), resolvedParams)) {
          matches.add(candidate);
        }
      }
      return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private List<ProjectModel.FunctionEntry> fallbackCandidates(
      String receiverFqn, String methodName, int arity) {
    TreeMap<String, ProjectModel.FunctionEntry> candidates = new TreeMap<>();
    Optional<TypeIndex.TypeInfo> receiver = model.index.find(receiverFqn);
    if (receiver.isEmpty()) return List.of();
    addCandidates(candidates, receiver.get().fqn(), methodName, arity);
    for (TypeIndex.TypeInfo parent : JavaAstSupport.superTypes(model, receiver.get())) {
      addCandidates(candidates, parent.fqn(), methodName, arity);
    }
    return List.copyOf(candidates.values());
  }

  private void addCandidates(
      Map<String, ProjectModel.FunctionEntry> out, String ownerFqn, String methodName, int arity) {
    for (ProjectModel.FunctionEntry entry : model.methods(ownerFqn, methodName)) {
      if (!entry.synthetic() && matchesArity(entry, arity)) {
        out.putIfAbsent(entry.key(), entry);
      }
    }
  }

  private static boolean matchesArity(ProjectModel.FunctionEntry entry, int argCount) {
    if (entry.arity() == argCount) return true;
    return entry.varArgs() && argCount >= entry.arity() - 1;
  }

  private static boolean paramsMatch(
      List<String> sourceParams, List<String> resolvedParams) {
    if (sourceParams.size() != resolvedParams.size()) return false;
    for (int i = 0; i < sourceParams.size(); i++) {
      if (!normalizeTypeForMatch(sourceParams.get(i))
          .equals(normalizeTypeForMatch(resolvedParams.get(i)))) {
        return false;
      }
    }
    return true;
  }

  private static final Pattern PACKAGE_PREFIX =
      Pattern.compile("(?:[a-z_$][\\w$]*\\.)+([A-Za-z_$][\\w$]*)");

  static String normalizeTypeForMatch(String raw) {
    if (raw == null) return "";
    String value = raw.replaceAll("\\s+", "");
    Matcher matcher = PACKAGE_PREFIX.matcher(value);
    StringBuilder stripped = new StringBuilder();
    while (matcher.find()) {
      matcher.appendReplacement(stripped, Matcher.quoteReplacement(matcher.group(1)));
    }
    matcher.appendTail(stripped);
    return stripped.toString().replace("...", "[]");
  }

  // ---------------------------------------------------------------- record accessors

  private Optional<ProjectModel.FunctionEntry> recordAccessor(
      String ownerFqn, String methodName, int arity) {
    if (arity != 0) return Optional.empty();
    Optional<TypeIndex.TypeInfo> ownerOpt = model.index.find(ownerFqn);
    if (ownerOpt.isEmpty()) return Optional.empty();
    TypeIndex.TypeInfo owner = ownerOpt.get();
    if (!(owner.declaration() instanceof RecordDeclaration record)) return Optional.empty();
    for (Parameter component : record.getParameters()) {
      if (component.getNameAsString().equals(methodName)) {
        return Optional.of(
            ensureSyntheticFunction(
                owner,
                methodName,
                "",
                List.of(),
                0,
                CoverageTracker.RECORD_ACCESSOR,
                "record",
                "high",
                SourceEvidence.at(owner.relativePath(), component)));
      }
    }
    return Optional.empty();
  }

  // ---------------------------------------------------------------- Lombok

  private Optional<ProjectModel.FunctionEntry> lombokAccessor(
      String ownerFqn, String methodName, int arity) {
    Optional<TypeIndex.TypeInfo> ownerOpt = model.index.find(ownerFqn);
    if (ownerOpt.isEmpty()) return Optional.empty();
    TypeIndex.TypeInfo owner = ownerOpt.get();
    TypeDeclaration<?> declaration = owner.declaration();
    Set<String> typeAnnotations = simpleAnnotationNames(declaration.getAnnotations());
    boolean typeGetter = hasAccessorAlternatives(typeAnnotations, LOMBOK_TYPE_GETTER);
    boolean typeSetter = hasAccessorAlternatives(typeAnnotations, LOMBOK_TYPE_SETTER);
    if (!typeGetter && !typeSetter) return Optional.empty();

    for (BodyDeclaration<?> member : declaration.getMembers()) {
      if (!(member instanceof FieldDeclaration field) || field.isStatic()) continue;
      for (VariableDeclarator variable : field.getVariables()) {
        String fieldName = variable.getNameAsString();
        boolean primitiveBoolean =
            variable.getType().isPrimitiveType()
                && variable.getType().asString().equals("boolean");
        String capitalized =
            fieldName.isEmpty()
                ? fieldName
                : Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
        String getterName;
        if (primitiveBoolean) {
          getterName =
              fieldName.length() > 2
                      && fieldName.startsWith("is")
                      && Character.isUpperCase(fieldName.charAt(2))
                  ? fieldName
                  : "is" + capitalized;
        } else {
          getterName = "get" + capitalized;
        }
        boolean getterEnabled = accessorEnabled(field, typeGetter, "Getter");
        boolean setterEnabled = accessorEnabled(field, typeSetter, "Setter");
        Evidence evidence = SourceEvidence.at(owner.relativePath(), field);
        if (getterEnabled && arity == 0 && methodName.equals(getterName)) {
          return Optional.of(
              ensureSyntheticFunction(
                  owner,
                  methodName,
                  "",
                  List.of(),
                  0,
                  CoverageTracker.LOMBOK_ACCESSOR,
                  "lombok",
                  "high",
                  evidence));
        }
        if (setterEnabled && arity == 1 && methodName.equals("set" + capitalized)) {
          String paramType = variable.getType().asString();
          return Optional.of(
              ensureSyntheticFunction(
                  owner,
                  methodName,
                  paramType,
                  List.of(paramType),
                  1,
                  CoverageTracker.LOMBOK_ACCESSOR,
                  "lombok",
                  "high",
                  evidence));
        }
      }
    }
    return Optional.empty();
  }

  private static Set<String> simpleAnnotationNames(List<AnnotationExpr> annotations) {
    return InjectionExtractor.simpleAnnotationNames(annotations);
  }

  private static boolean hasAccessorAlternatives(Set<String> annotations, Set<String> candidates) {
    for (String candidate : candidates) {
      if (annotations.contains(candidate)) return true;
    }
    return false;
  }

  private static boolean accessorEnabled(
      FieldDeclaration field, boolean typeLevel, String annotationName) {
    Optional<AnnotationExpr> annotation = AnnotationSupport.find(field.getAnnotations(), annotationName);
    if (annotation.isPresent()) return !isAccessLevelNone(annotation.get());
    return typeLevel;
  }

  private static boolean isAccessLevelNone(AnnotationExpr annotation) {
    for (Expression expression : AnnotationSupport.attributeExpressions(annotation, "value")) {
      if (expression.toString().endsWith("NONE")) return true;
    }
    return false;
  }

  private ProjectModel.FunctionEntry ensureSyntheticFunction(
      TypeIndex.TypeInfo owner,
      String name,
      String paramTypes,
      List<String> parameterTypes,
      int arity,
      String heuristicId,
      String generatedBy,
      String confidence,
      Evidence evidence) {
    String key = KeyFactory.functionKey(owner.fqn(), name, paramTypes);
    Optional<ProjectModel.FunctionEntry> existing = model.function(key);
    if (existing.isPresent()) return existing.get();
    String signature = name + "(" + paramTypes + ")";
    ProjectModel.FunctionEntry entry =
        new ProjectModel.FunctionEntry(
            key,
            owner.fqn(),
            name,
            signature,
            paramTypes,
            parameterTypes,
            arity,
            false,
            false,
            false,
            false,
            true,
            heuristicId,
            "1",
            Set.of());
    String ownerKey = KeyFactory.typeKey(owner.fqn());
    Map<String, Object> metadata = new TreeMap<>();
    metadata.put("ownerKey", ownerKey);
    metadata.put("signature", signature);
    metadata.put("visibility", "public");
    metadata.put("isStatic", false);
    metadata.put("isConstructor", false);
    metadata.put("annotations", List.of());
    metadata.put("synthetic", true);
    metadata.put("generatedBy", generatedBy);
    metadata.put("heuristicId", heuristicId);
    metadata.put("heuristicVersion", "1");
    collector.addNode(
        new NodeFact(
            key,
            "function",
            name,
            owner.fqn() + "#" + signature,
            "java",
            owner.moduleKey(),
            ownerKey,
            "inferred",
            confidence,
            metadata,
            List.of(evidence)));
    model.registerSynthetic(entry);
    tracker.increment(CoverageTracker.SYNTHETIC_FUNCTIONS);
    return entry;
  }

  private Optional<ProjectModel.FunctionEntry> springDataCrud(
      String repoFqn,
      String methodName,
      int arity,
      TypeIndex.TypeInfo callerType) {
    RepositoryInfo repo = repositories.get(repoFqn);
    if (repo == null) return Optional.empty();
    CrudSpec spec = null;
    for (CrudSpec candidate : CRUD_SPECS) {
      if (candidate.name().equals(methodName) && candidate.arity() == arity) {
        spec = candidate;
        break;
      }
    }
    if (spec == null) return Optional.empty();
    String paramType = crudParamType(spec, repo);
    String paramTypes = spec.arity() == 0 ? "" : paramType;
    List<String> parameterTypes = spec.arity() == 0 ? List.of() : List.of(paramType);
    Optional<TypeIndex.TypeInfo> repoType = model.index.find(repoFqn);
    if (repoType.isEmpty()) return Optional.empty();
    boolean created = !model.hasFunction(KeyFactory.functionKey(repoFqn, methodName, paramTypes));
    ProjectModel.FunctionEntry entry =
        ensureSyntheticFunction(
            repoType.get(),
            methodName,
            paramTypes,
            parameterTypes,
            spec.arity(),
            CoverageTracker.SPRING_DATA_CRUD,
            "spring-data",
            "high",
            SourceEvidence.at(repo.relativePath(), repo.location()));
    if (created) {
      if (spec.kind().equals("reads")) {
        collector.addRuleRepositoryQuery(
            new RuleFacts.RepositoryQueryFact(
                entry.key(),
                List.of(),
                false,
                false,
                SourceEvidence.at(repo.relativePath(), repo.location())));
      }
      Optional<String> table = tableFor(repo, repoType.get());
      if (table.isPresent()) {
        addDataAccess(
            entry.key(),
            table.get(),
            spec.kind(),
            spec.operation(),
            "jpa_method",
            "inferred",
            "high",
            CoverageTracker.SPRING_DATA_CRUD,
            "1",
            SourceEvidence.at(repo.relativePath(), repo.location()));
      }
    }
    return Optional.of(entry);
  }

  private static String crudParamType(CrudSpec spec, RepositoryInfo repo) {
    return switch (spec.paramKind()) {
      case NONE -> "";
      case ENTITY -> repo.entitySimple();
      case ID -> repo.idType();
      case ITERABLE_ENTITY -> "Iterable<" + repo.entitySimple() + ">";
      case ITERABLE_ID -> "Iterable<" + repo.idType() + ">";
    };
  }

  // ---------------------------------------------------------------- logging

  private boolean isLoggingCall(
      MethodCallExpr call, JavaAstSupport.ReceiverType receiver, TypeIndex.TypeInfo callerType) {
    String method = call.getNameAsString();
    if (!LOGGER_METHODS.contains(method)) return false;
    String simple = receiver.simpleName();
    String identity = receiver.identity();
    if (LOGGER_TYPE_SIMPLE.contains(simple)
        || identity.endsWith(".Logger")
        || identity.endsWith(".Log")) {
      return true;
    }
    if ("LoggerFactory".equals(simple) && "getLogger".equals(method)) return true;
    Expression scope = call.getScope().map(JavaAstSupport::unwrap).orElse(null);
    if (scope instanceof NameExpr nameExpr
        && (nameExpr.getNameAsString().equals("log") || nameExpr.getNameAsString().equals("logger"))) {
      for (String annotation : model.annotationsOf(callerType.fqn())) {
        if (LOGGING_ANNOTATIONS.contains(annotation)) return true;
      }
    }
    return false;
  }

  // ---------------------------------------------------------------- clientes HTTP / Feign

  private Optional<ExternalOutcome> detectExternalCall(
      MethodCallExpr call,
      TypeIndex.TypeInfo callerType,
      Node callable,
      JavaAstSupport.ReceiverType receiver,
      Set<MethodCallExpr> consumed) {
    String methodName = call.getNameAsString();
    boolean restTemplate =
        "RestTemplate".equals(receiver.simpleName())
            || receiver.identity().endsWith(".RestTemplate");
    if (restTemplate && REST_TEMPLATE_METHODS.containsKey(methodName)) {
      return Optional.of(detectRestTemplate(call, callerType, callable, methodName));
    }
    return detectRestClientChain(call, callerType, callable, consumed);
  }

  private ExternalOutcome detectRestTemplate(
      MethodCallExpr call, TypeIndex.TypeInfo callerType, Node callable, String methodName) {
    String httpMethod = REST_TEMPLATE_METHODS.get(methodName);
    if ("EXCHANGE".equals(httpMethod)) {
      if (call.getArguments().size() < 2) {
        return unresolvedExternal(
            "resttemplate", "ANY", false, "EXTERNAL_CALL_UNRESOLVED", "unsupported", "exchange sem método HTTP");
      }
      Optional<String> parsedMethod = parseHttpMethodExpression(call.getArgument(1));
      if (parsedMethod.isEmpty()) {
        return unresolvedExternal(
            "resttemplate", "ANY", false, "EXTERNAL_CALL_UNRESOLVED", "unsupported", "HttpMethod não literal");
      }
      httpMethod = parsedMethod.get();
    }
    if (call.getArguments().isEmpty()) {
      return unresolvedExternal(
          "resttemplate", httpMethod, true, "EXTERNAL_URL_UNRESOLVED", "dynamic", "URL ausente");
    }
    JavaStringResolver.ResolvedString resolved =
        stringResolver.resolve(call.getArgument(0), callerType, callable);
    if (resolved.value() == null) {
      return unresolvedExternal(
          "resttemplate",
          httpMethod,
          true,
          "EXTERNAL_URL_UNRESOLVED",
          "dynamic",
          safeExpressionHint(call.getArgument(0)));
    }
    Optional<ExternalUrls.ParsedUrl> parsed = ExternalUrls.parseAbsolute(resolved.value());
    if (parsed.isEmpty()) {
      return unresolvedExternal(
          "resttemplate",
          httpMethod,
          true,
          "EXTERNAL_URL_UNRESOLVED",
          "dynamic",
          safeExpressionHint(call.getArgument(0)));
    }
    return new ExternalOutcome(
        true,
        "resttemplate",
        httpMethod,
        parsed.get(),
        false,
        null,
        null,
        null,
        resolved.configEvidence());
  }

  private Optional<ExternalOutcome> detectRestClientChain(
      MethodCallExpr outermost,
      TypeIndex.TypeInfo callerType,
      Node callable,
      Set<MethodCallExpr> consumed) {
    List<MethodCallExpr> chain = new ArrayList<>();
    Expression current = outermost;
    while (current instanceof MethodCallExpr call) {
      chain.add(call);
      current = call.getScope().orElse(null);
      if (current == null) break;
    }
    if (current == null) return Optional.empty();
    JavaAstSupport.ReceiverType rootType = receiverType(current, callerType, callable);
    String rootSimple = rootType.simpleName();
    if (!rootSimple.equals("RestClient") && !rootSimple.equals("WebClient")) {
      return Optional.empty();
    }
    boolean hasVerb = false;
    boolean hasUri = false;
    String httpMethod = null;
    boolean methodUnsupported = false;
    for (MethodCallExpr call : chain) {
      String name = call.getNameAsString();
      if (CLIENT_VERBS.contains(name)) {
        hasVerb = true;
        if (httpMethod == null) httpMethod = name.toUpperCase(java.util.Locale.ROOT);
      } else if (name.equals("method") && call.getArguments().size() == 1) {
        hasVerb = true;
        Optional<String> parsed = parseHttpMethodExpression(call.getArgument(0));
        if (parsed.isPresent() && httpMethod == null) httpMethod = parsed.get();
        else if (parsed.isEmpty()) methodUnsupported = true;
      } else if (name.equals("uri") && call.getArguments().size() >= 1) {
        hasUri = true;
      }
    }
    if (!hasVerb && !hasUri) return Optional.empty();
    for (MethodCallExpr call : chain) consumed.add(call);
    String client = rootSimple.equals("RestClient") ? "restclient" : "webclient";
    if (!hasVerb || methodUnsupported || httpMethod == null) {
      return Optional.of(
          unresolvedExternal(
              client,
              "ANY",
              false,
              "EXTERNAL_CALL_UNRESOLVED",
              "unsupported",
              "método HTTP dinâmico ou ausente na cadeia"));
    }
    Optional<MethodCallExpr> uriCall =
        chain.stream()
            .filter(c -> c.getNameAsString().equals("uri") && c.getArguments().size() >= 1)
            .findFirst();
    JavaStringResolver.ResolvedString uriResolved =
        new JavaStringResolver.ResolvedString("", List.of());
    if (uriCall.isPresent()) {
      uriResolved = stringResolver.resolve(uriCall.get().getArgument(0), callerType, callable);
      if (uriResolved.value() == null) {
        return Optional.of(
            unresolvedExternal(
                client,
                httpMethod,
                true,
                "EXTERNAL_URL_UNRESOLVED",
                "dynamic",
                safeExpressionHint(uriCall.get().getArgument(0))));
      }
    }
    Optional<ClientBase> base = clientBaseForExpression(current, callerType, callable);
    List<Evidence> extraEvidence = new ArrayList<>();
    base.ifPresent(value -> extraEvidence.addAll(value.configEvidence()));
    extraEvidence.addAll(uriResolved.configEvidence());
    if (!startsWithHttp(uriResolved.value()) && base.isEmpty()) {
      return Optional.of(
          unresolvedExternal(
              client,
              httpMethod,
              true,
              "EXTERNAL_URL_UNRESOLVED",
              "dynamic",
              "URL base do cliente não resolvida"));
    }
    String baseRaw = base.map(ClientBase::baseUrl).orElse(null);
    Optional<ExternalUrls.ParsedUrl> parsed = ExternalUrls.resolve(baseRaw, uriResolved.value());
    if (parsed.isEmpty()) {
      return Optional.of(
          unresolvedExternal(
              client,
              httpMethod,
              true,
              "EXTERNAL_URL_UNRESOLVED",
              "dynamic",
              "URL base relativa inválida"));
    }
    ExternalOutcome outcome =
        new ExternalOutcome(
            true, client, httpMethod, parsed.get(), false, null, null, null, List.copyOf(extraEvidence));
    return Optional.of(outcome);
  }

  private Optional<ClientBase> clientBaseForExpression(
      Expression root, TypeIndex.TypeInfo callerType, Node callable) {
    if (root instanceof NameExpr name) {
      Optional<VariableDeclarator> local = JavaAstSupport.findLocal(callable, name.getNameAsString());
      if (local.isPresent() && local.get().getInitializer().isPresent()) {
        Optional<ClientBase> fromInitializer =
            findClientBase(local.get().getInitializer().get(), callerType, callable);
        if (fromInitializer.isPresent()) return fromInitializer;
      }
      Optional<JavaAstSupport.FieldInfo> field =
          JavaAstSupport.findField(model, callerType.fqn(), name.getNameAsString());
      if (field.isPresent()) {
        ClientBase fromField =
            clientBases.get(field.get().declaringType().fqn() + "|" + name.getNameAsString());
        if (fromField != null) return Optional.of(fromField);
        if (field.get().variable().getInitializer().isPresent()) {
          return findClientBase(
              field.get().variable().getInitializer().get(), field.get().declaringType(), null);
        }
      }
    } else if (root instanceof FieldAccessExpr access) {
      String name = access.getNameAsString();
      Optional<JavaAstSupport.FieldInfo> field = JavaAstSupport.findField(model, callerType.fqn(), name);
      if (field.isPresent()) {
        ClientBase fromField = clientBases.get(field.get().declaringType().fqn() + "|" + name);
        if (fromField != null) return Optional.of(fromField);
      }
    }
    return Optional.empty();
  }

  private static boolean startsWithHttp(String value) {
    return value != null && (value.startsWith("http://") || value.startsWith("https://"));
  }

  private ExternalOutcome unresolvedExternal(
      String client,
      String httpMethod,
      boolean urlFailure,
      String code,
      String reason,
      String hint) {
    return new ExternalOutcome(
        false, client, httpMethod, null, urlFailure, code, reason, hint, List.of());
  }

  private void handleExternal(
      MethodCallExpr call,
      TypeIndex.TypeInfo callerType,
      ProjectModel.FunctionEntry caller,
      ExternalOutcome outcome,
      Evidence evidence) {
    if (outcome.resolved() && outcome.url() != null) {
      ExternalUrls.ParsedUrl url = outcome.url();
      List<Evidence> allEvidence = new ArrayList<>();
      allEvidence.add(evidence);
      allEvidence.addAll(outcome.extraEvidence());
      String serviceKey = "external_service:http:" + url.origin();
      Map<String, Object> metadata = new TreeMap<>();
      metadata.put("name", url.host());
      metadata.put("host", url.host());
      metadata.put("baseUrl", url.origin());
      metadata.put("category", "http_api");
      metadata.put("protocol", url.protocol());
      metadata.put("heuristicId", CoverageTracker.HTTP_CLIENT_PATTERN);
      metadata.put("heuristicVersion", "1");
      collector.addNode(
          new NodeFact(
              serviceKey,
              "external_service",
              url.host(),
              url.origin(),
              null,
              callerType.moduleKey(),
              null,
              "inferred",
              "medium",
              metadata,
              allEvidence));
      String discriminator =
          outcome.client() + "|" + outcome.httpMethod() + "|" + url.target();
      Map<String, Object> attributes = new TreeMap<>();
      attributes.put("protocol", url.protocol());
      attributes.put("httpMethod", outcome.httpMethod());
      attributes.put("target", url.target());
      attributes.put("client", outcome.client());
      String edgeKey =
          KeyFactory.edgeKey("calls_external", caller.key(), serviceKey, discriminator);
      collector.addEdge(
          new EdgeFact(
              edgeKey,
              "calls_external",
              caller.key(),
              serviceKey,
              discriminator,
              "inferred",
              "medium",
              CoverageTracker.HTTP_CLIENT_PATTERN,
              "1",
              attributes,
              allEvidence));
      recordRuleCallSite(
          caller,
          call,
          evidence.path(),
          serviceKey,
          "calls_external",
          "inferred",
          "medium",
          CoverageTracker.HTTP_CLIENT_PATTERN,
          "1");
      tracker.increment(CoverageTracker.CALL_SITES);
      tracker.increment(CoverageTracker.EXTERNAL_CALLS);
      tracker.increment("calls_by_heuristic." + CoverageTracker.HTTP_CLIENT_PATTERN);
      return;
    }

    String reason = outcome.diagnosticReason() == null ? "dynamic" : outcome.diagnosticReason();
    String hint = TextSafety.sanitize(outcome.safeHint(), 160);
    String identity =
        "external|"
            + outcome.client()
            + "|"
            + outcome.httpMethod()
            + "|"
            + caller.key()
            + "|"
            + call.getNameAsString()
            + "/"
            + call.getArguments().size();
    String unresolvedKey = KeyFactory.unresolvedKey("java", reason, identity);
    UnresolvedSupport.ensure(
        callerType,
        unresolvedKey,
        outcome.client(),
        null,
        reason,
        hint,
        "external_service",
        evidence,
        collector);
    Map<String, Object> attributes = new TreeMap<>();
    attributes.put("client", outcome.client());
    attributes.put("httpMethod", outcome.httpMethod());
    String discriminator = outcome.client() + "|" + outcome.httpMethod() + "|" + hint;
    String edgeKey =
        KeyFactory.edgeKey("calls_external", caller.key(), unresolvedKey, discriminator);
    collector.addEdge(
        new EdgeFact(
            edgeKey,
            "calls_external",
            caller.key(),
            unresolvedKey,
            discriminator,
            "direct",
            null,
            null,
            null,
            attributes,
            List.of(evidence)));
    recordRuleCallSite(
        caller,
        call,
        evidence.path(),
        unresolvedKey,
        "calls_external",
        "direct",
        null,
        null,
        null);
    Map<String, Object> details = new TreeMap<>();
    details.put("client", outcome.client());
    details.put("httpMethod", outcome.httpMethod());
    details.put("reason", reason);
    details.put("hint", hint);
    diagnostic(
        outcome.diagnosticCode() == null ? "EXTERNAL_CALL_UNRESOLVED" : outcome.diagnosticCode(),
        outcome.urlFailure()
            ? "URL de chamada externa não resolvida/normalizável; serviço não inventado"
            : "Chamada a cliente HTTP não resolvida; serviço não inventado",
        callerType,
        call,
        details);
    tracker.increment(CoverageTracker.CALL_SITES);
    tracker.increment(CoverageTracker.CALLS_UNRESOLVED);
    tracker.increment("calls_unresolved_by_reason." + reason);
    tracker.increment("calls_by_heuristic." + CoverageTracker.HTTP_CLIENT_PATTERN);
    if (outcome.urlFailure()) tracker.increment(CoverageTracker.EXTERNAL_URLS_UNRESOLVED);
  }

  private void handleFeignCall(
      MethodCallExpr call,
      TypeIndex.TypeInfo callerType,
      Node callable,
      ProjectModel.FunctionEntry caller,
      JavaAstSupport.ReceiverType receiver,
      Evidence evidence) {
    Optional<TypeIndex.TypeInfo> feignType = model.index.find(receiver.projectFqn());
    if (feignType.isEmpty()) {
      handleExternal(
          call,
          callerType,
          caller,
          unresolvedExternal(
              "feign", "ANY", true, "EXTERNAL_URL_UNRESOLVED", "dynamic", "tipo @FeignClient ausente"),
          evidence);
      return;
    }
    TypeDeclaration<?> declaration = feignType.get().declaration();
    Optional<AnnotationExpr> feignAnnotation =
        AnnotationSupport.find(declaration.getAnnotations(), "FeignClient");
    if (feignAnnotation.isEmpty()) {
      handleExternal(
          call,
          callerType,
          caller,
          unresolvedExternal(
              "feign", "ANY", true, "EXTERNAL_URL_UNRESOLVED", "dynamic", "@FeignClient sem url"),
          evidence);
      return;
    }
    Optional<MethodDeclaration> targetMethod = feignTargetMethod(call, declaration);
    if (targetMethod.isEmpty()) {
      handleExternal(
          call,
          callerType,
          caller,
          unresolvedExternal(
              "feign",
              "ANY",
              false,
              "EXTERNAL_CALL_UNRESOLVED",
              "unsupported",
              "método @FeignClient não resolvido"),
          evidence);
      return;
    }
    List<Expression> urlExpressions =
        AnnotationSupport.attributeExpressions(feignAnnotation.get(), "url");
    if (urlExpressions.size() != 1) {
      handleExternal(
          call,
          callerType,
          caller,
          unresolvedExternal(
              "feign", "ANY", true, "EXTERNAL_URL_UNRESOLVED", "dynamic", "url do @FeignClient ausente"),
          evidence);
      return;
    }
    JavaStringResolver.ResolvedString rawUrl =
        stringResolver.resolve(urlExpressions.get(0), feignType.get(), null);
    JavaStringResolver.ResolvedString resolvedUrl = rawUrl;
    if (resolvedUrl.value() != null && resolvedUrl.value().startsWith("${")) {
      resolvedUrl = stringResolver.resolvePlaceholderLiteral(resolvedUrl.value());
    }
    if (resolvedUrl.value() == null) {
      handleExternal(
          call,
          callerType,
          caller,
          unresolvedExternal(
              "feign", "ANY", true, "EXTERNAL_URL_UNRESOLVED", "dynamic", "url do @FeignClient não resolvida"),
          evidence);
      return;
    }
    FeignMapping mapping = feignMapping(targetMethod.get());
    if (!mapping.valid()) {
      handleExternal(
          call,
          callerType,
          caller,
          unresolvedExternal(
              "feign",
              mapping.httpMethod(),
              mapping.urlFailure(),
              mapping.diagnosticCode(),
              mapping.reason(),
              mapping.hint()),
          evidence);
      return;
    }
    Optional<ExternalUrls.ParsedUrl> parsed =
        ExternalUrls.resolve(resolvedUrl.value(), mapping.path());
    if (parsed.isEmpty()) {
      handleExternal(
          call,
          callerType,
          caller,
          unresolvedExternal(
              "feign",
              mapping.httpMethod(),
              true,
              "EXTERNAL_URL_UNRESOLVED",
              "dynamic",
              "url do @FeignClient inválida"),
          evidence);
      return;
    }
    handleExternal(
        call,
        callerType,
        caller,
        new ExternalOutcome(
            true,
            "feign",
            mapping.httpMethod(),
            parsed.get(),
            false,
            null,
            null,
            null,
            resolvedUrl.configEvidence()),
        evidence);
  }

  private Optional<MethodDeclaration> feignTargetMethod(
      MethodCallExpr call, TypeDeclaration<?> declaration) {
    List<MethodDeclaration> matches = new ArrayList<>();
    for (BodyDeclaration<?> member : declaration.getMembers()) {
      if (member instanceof MethodDeclaration method
          && method.getNameAsString().equals(call.getNameAsString())
          && method.getParameters().size() == call.getArguments().size()) {
        matches.add(method);
      }
    }
    return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
  }

  private record FeignMapping(
      boolean valid,
      String httpMethod,
      String path,
      String reason,
      String hint,
      String diagnosticCode,
      boolean urlFailure) {}

  private FeignMapping feignMapping(MethodDeclaration method) {
    List<AnnotationExpr> annotations = method.getAnnotations();
    String httpMethod = null;
    AnnotationExpr mappingAnnotation = null;
    for (AnnotationExpr annotation : annotations) {
      String simple = AnnotationSupport.simpleName(annotation);
      switch (simple) {
        case "GetMapping" -> {
          httpMethod = "GET";
          mappingAnnotation = annotation;
        }
        case "PostMapping" -> {
          httpMethod = "POST";
          mappingAnnotation = annotation;
        }
        case "PutMapping" -> {
          httpMethod = "PUT";
          mappingAnnotation = annotation;
        }
        case "DeleteMapping" -> {
          httpMethod = "DELETE";
          mappingAnnotation = annotation;
        }
        case "PatchMapping" -> {
          httpMethod = "PATCH";
          mappingAnnotation = annotation;
        }
        case "RequestMapping" -> {
          mappingAnnotation = annotation;
          httpMethod = feignRequestMappingMethod(annotation).orElse("ANY");
        }
        default -> {
          // não é anotação de mapping
        }
      }
      if (mappingAnnotation != null) break;
    }
    if (mappingAnnotation == null) {
      return new FeignMapping(
          false,
          "ANY",
          "",
          "unsupported",
          "método @FeignClient sem anotação de mapping",
          "EXTERNAL_CALL_UNRESOLVED",
          false);
    }
    AnnotationSupport.LiteralStrings paths =
        AnnotationSupport.literalStrings(mappingAnnotation, "value", "path");
    if (!paths.unresolvedHints().isEmpty()) {
      return new FeignMapping(
          false,
          httpMethod == null ? "ANY" : httpMethod,
          "",
          "unsupported",
          "path de mapping @FeignClient não literal",
          "EXTERNAL_CALL_UNRESOLVED",
          false);
    }
    if (paths.values().size() > 1) {
      return new FeignMapping(
          false,
          httpMethod == null ? "ANY" : httpMethod,
          "",
          "unsupported",
          "múltiplos paths em @FeignClient não suportados",
          "EXTERNAL_CALL_UNRESOLVED",
          false);
    }
    String path = paths.values().isEmpty() ? "" : paths.values().get(0);
    return new FeignMapping(true, httpMethod == null ? "ANY" : httpMethod, path, null, null, null, false);
  }

  private Optional<String> feignRequestMappingMethod(AnnotationExpr annotation) {
    List<Expression> expressions = AnnotationSupport.attributeExpressions(annotation, "method");
    if (expressions.isEmpty()) return Optional.of("ANY");
    List<String> hints = new ArrayList<>();
    String method = null;
    for (Expression expression : expressions) {
      List<Expression> flat = new ArrayList<>();
      flattenArray(expression, flat);
      for (Expression value : flat) {
        Optional<String> parsed = parseHttpMethodExpression(value);
        if (parsed.isPresent()) {
          if (method == null) method = parsed.get();
        } else {
          hints.add(value.toString());
        }
      }
    }
    if (!hints.isEmpty()) return Optional.empty();
    return Optional.of(method == null ? "ANY" : method);
  }

  private static void flattenArray(Expression expression, List<Expression> out) {
    if (expression instanceof ArrayInitializerExpr array) {
      for (Expression value : array.getValues()) flattenArray(value, out);
    } else {
      out.add(expression);
    }
  }

  private Optional<String> parseHttpMethodExpression(Expression expression) {
    Expression expr = JavaAstSupport.unwrap(expression);
    if (expr instanceof FieldAccessExpr access) {
      String name = access.getNameAsString().toUpperCase(java.util.Locale.ROOT);
      if (HTTP_METHODS.contains(name)) return Optional.of(name);
    }
    if (expr instanceof NameExpr nameExpr) {
      String name = nameExpr.getNameAsString().toUpperCase(java.util.Locale.ROOT);
      if (HTTP_METHODS.contains(name)) return Optional.of(name);
    }
    return Optional.empty();
  }

  // ---------------------------------------------------------------- tipos de receptor

  private JavaAstSupport.ReceiverType receiverType(
      Expression scope, TypeIndex.TypeInfo contextType, Node callable) {
    if (scope == null) {
      return new JavaAstSupport.ReceiverType(
          contextType.fqn(), contextType.simpleName(), contextType.fqn());
    }
    Expression expr = JavaAstSupport.unwrap(scope);
    if (expr instanceof ThisExpr) {
      return new JavaAstSupport.ReceiverType(
          contextType.fqn(), contextType.simpleName(), contextType.fqn());
    }
    if (expr instanceof SuperExpr) {
      List<TypeIndex.TypeInfo> parents = JavaAstSupport.superTypes(model, contextType);
      if (!parents.isEmpty()) {
        TypeIndex.TypeInfo parent = parents.get(0);
        return new JavaAstSupport.ReceiverType(parent.fqn(), parent.simpleName(), parent.fqn());
      }
      return JavaAstSupport.ReceiverType.unknown();
    }
    if (expr instanceof NameExpr nameExpr) {
      String name = nameExpr.getNameAsString();
      Optional<Parameter> parameter = JavaAstSupport.findParameter(callable, name);
      if (parameter.isPresent()) {
        return JavaAstSupport.receiverTypeFromAst(model, parameter.get().getType(), contextType);
      }
      Optional<VariableDeclarator> local = JavaAstSupport.findLocal(callable, name);
      if (local.isPresent()) {
        return JavaAstSupport.receiverTypeFromAst(model, local.get().getType(), contextType);
      }
      Optional<JavaAstSupport.FieldInfo> field = JavaAstSupport.findField(model, contextType.fqn(), name);
      if (field.isPresent()) {
        return JavaAstSupport.receiverTypeFromAst(
            model, field.get().variable().getType(), field.get().declaringType());
      }
      Optional<String> typeFqn = model.index.resolveTypeFqn(name, contextType);
      if (typeFqn.isPresent()) {
        TypeIndex.TypeInfo typeInfo = model.index.find(typeFqn.get()).orElse(contextType);
        return new JavaAstSupport.ReceiverType(
            typeInfo.fqn(), typeInfo.simpleName(), typeInfo.fqn());
      }
      if (!name.isEmpty() && Character.isUpperCase(name.charAt(0))) {
        return new JavaAstSupport.ReceiverType(null, name, name);
      }
      return JavaAstSupport.ReceiverType.unknown();
    }
    if (expr instanceof FieldAccessExpr access) {
      if (access.getScope() instanceof ThisExpr) {
        Optional<JavaAstSupport.FieldInfo> field =
            JavaAstSupport.findField(model, contextType.fqn(), access.getNameAsString());
        if (field.isPresent()) {
          return JavaAstSupport.receiverTypeFromAst(
              model, field.get().variable().getType(), field.get().declaringType());
        }
      }
      Optional<String> scopeType = model.index.resolveTypeFqn(access.getScope().toString(), contextType);
      if (scopeType.isPresent()) {
        Optional<JavaAstSupport.FieldInfo> field =
            JavaAstSupport.findField(model, scopeType.get(), access.getNameAsString());
        if (field.isPresent()) {
          return JavaAstSupport.receiverTypeFromAst(
              model, field.get().variable().getType(), field.get().declaringType());
        }
      }
      return JavaAstSupport.ReceiverType.unknown();
    }
    if (expr instanceof ObjectCreationExpr creation) {
      TypeIndex.Resolution resolution = model.index.resolve(creation.getType(), contextType);
      if (resolution instanceof TypeIndex.Resolved resolved) {
        return new JavaAstSupport.ReceiverType(
            resolved.fqn(), creation.getType().getNameAsString(), resolved.fqn());
      }
      return new JavaAstSupport.ReceiverType(
          null, creation.getType().getNameAsString(), creation.getType().getNameAsString());
    }
    if (expr instanceof CastExpr cast) {
      return JavaAstSupport.receiverTypeFromAst(model, cast.getType(), contextType);
    }
    if (expr instanceof MethodCallExpr methodCall) {
      try {
        String described = methodCall.calculateResolvedType().describe();
        String raw = described;
        int generic = raw.indexOf('<');
        if (generic >= 0) raw = raw.substring(0, generic);
        if (model.index.find(raw).isPresent()) {
          TypeIndex.TypeInfo info = model.index.find(raw).get();
          return new JavaAstSupport.ReceiverType(info.fqn(), info.simpleName(), info.fqn());
        }
        int dot = raw.lastIndexOf('.');
        String simple = dot >= 0 ? raw.substring(dot + 1) : raw;
        return new JavaAstSupport.ReceiverType(null, simple, raw);
      } catch (RuntimeException e) {
        return JavaAstSupport.ReceiverType.unknown();
      }
    }
    return JavaAstSupport.ReceiverType.unknown();
  }

  private static String safeExpressionHint(Expression expression) {
    Expression expr = JavaAstSupport.unwrap(expression);
    if (expr instanceof NameExpr name) return TextSafety.sanitize(name.getNameAsString(), 120);
    if (expr instanceof FieldAccessExpr access) {
      return TextSafety.sanitize(access.getNameAsString(), 120);
    }
    if (expr instanceof MethodCallExpr call) {
      return TextSafety.sanitize(call.getNameAsString() + "(...)", 120);
    }
    return "expressão dinâmica";
  }

  private static String rawTypeSimpleName(ClassOrInterfaceType type) {
    String scope = type.getNameWithScope();
    int dot = scope.lastIndexOf('.');
    return dot >= 0 ? scope.substring(dot + 1) : scope;
  }

  private void diagnostic(
      String code,
      String message,
      TypeIndex.TypeInfo type,
      Node location,
      Map<String, Object> details) {
    collector.addDiagnostic(
        SourceEvidence.diagnostic(code, "warning", message, type.relativePath(), location, details));
  }

  private static int rangeLine(Node node, boolean begin) {
    return node.getRange().map(r -> begin ? r.begin.line : r.end.line).orElse(0);
  }

  private static int rangeCol(Node node, boolean begin) {
    return node.getRange().map(r -> begin ? r.begin.column : r.end.column).orElse(0);
  }
}
