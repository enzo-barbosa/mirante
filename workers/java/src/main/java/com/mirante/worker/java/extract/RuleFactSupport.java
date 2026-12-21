package com.mirante.worker.java.extract;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CompactConstructorDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.ast.stmt.DoStmt;
import com.github.javaparser.ast.stmt.ExpressionStmt;
import com.github.javaparser.ast.stmt.ForEachStmt;
import com.github.javaparser.ast.stmt.ForStmt;
import com.github.javaparser.ast.stmt.Statement;
import com.github.javaparser.ast.stmt.WhileStmt;
import com.github.javaparser.ast.type.ArrayType;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.KeyFactory;
import com.mirante.worker.java.facts.RuleFacts;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Extrai o bloco aditivo {@code ruleFacts} (ADR-0015) de forma determinística e sem literais. */
final class RuleFactSupport {

  private static final Set<String> COLLECTION_TYPES =
      Set.of(
          "List",
          "ArrayList",
          "LinkedList",
          "Set",
          "HashSet",
          "LinkedHashSet",
          "TreeSet",
          "Collection",
          "Iterable",
          "Queue",
          "Deque",
          "ArrayDeque",
          "Vector",
          "Stack",
          "Stream",
          "Page",
          "Slice");

  private static final Set<String> STREAM_METHODS =
      Set.of(
          "forEach",
          "map",
          "mapToInt",
          "mapToLong",
          "mapToDouble",
          "mapToObj",
          "flatMap",
          "filter",
          "peek",
          "collect",
          "reduce",
          "anyMatch",
          "allMatch",
          "noneMatch",
          "sorted",
          "distinct",
          "limit",
          "skip",
          "takeWhile",
          "dropWhile",
          "findFirst",
          "findAny",
          "max",
          "min",
          "count");

  private RuleFactSupport() {}

  record TransactionalState(boolean transactional, boolean readOnly) {}

  private record AssociationInfo(String ownerTypeKey, String fieldName, String fetch) {}

  private record StatementContext(
      boolean standalone,
      String blockId,
      int statementIndex,
      List<String> assignedSymbols) {}

  static TransactionalState transactionalState(
      List<AnnotationExpr> methodAnnotations, List<AnnotationExpr> typeAnnotations) {
    Optional<AnnotationExpr> methodTx = AnnotationSupport.find(methodAnnotations, "Transactional");
    Optional<AnnotationExpr> typeTx = AnnotationSupport.find(typeAnnotations, "Transactional");
    Optional<AnnotationExpr> effective = methodTx.isPresent() ? methodTx : typeTx;
    if (effective.isEmpty()) return new TransactionalState(false, false);
    boolean readOnly =
        AnnotationSupport.booleanAttribute(effective.get(), "readOnly").orElse(false);
    return new TransactionalState(true, readOnly);
  }

  static void emitFunctionFact(
      FactCollector collector,
      ProjectModel.FunctionEntry entry,
      Type returnType,
      TransactionalState transaction,
      boolean async) {
    if (entry.constructor() || returnType == null) return;
    String normalized = normalizeType(returnType);
    if (normalized.isEmpty()) return;
    collector.addRuleFunction(
        new RuleFacts.FunctionFact(
            entry.key(),
            normalized,
            returnsCollection(returnType),
            transaction.transactional(),
            transaction.readOnly(),
            async));
  }

  static String normalizeType(Type type) {
    if (type == null) return "";
    return TextSafety.sanitize(type.asString().replaceAll("\\s+", " ").trim(), 240);
  }

  static boolean returnsCollection(Type type) {
    if (type instanceof ArrayType) return true;
    if (type instanceof ClassOrInterfaceType cit) {
      return COLLECTION_TYPES.contains(cit.getNameAsString());
    }
    return false;
  }

  static void emitAllLoops(
      Node callable,
      ProjectModel.FunctionEntry caller,
      String relativePath,
      FactCollector collector) {
    if (callable == null) return;
    for (ForEachStmt loop : callable.findAll(ForEachStmt.class)) addLoop(loop, caller, relativePath, collector);
    for (ForStmt loop : callable.findAll(ForStmt.class)) addLoop(loop, caller, relativePath, collector);
    for (WhileStmt loop : callable.findAll(WhileStmt.class)) addLoop(loop, caller, relativePath, collector);
    for (DoStmt loop : callable.findAll(DoStmt.class)) addLoop(loop, caller, relativePath, collector);
    for (LambdaExpr lambda : callable.findAll(LambdaExpr.class)) {
      if (lambdaLoopKind(lambda) != null) addLoop(lambda, caller, relativePath, collector);
    }
  }

  static RuleFacts.CallSiteFact callSiteFact(
      ProjectModel.FunctionEntry caller,
      String relativePath,
      Node location,
      String targetKey,
      String edgeKind,
      String derivation,
      String confidence,
      String heuristicId,
      String heuristicVersion,
      int order,
      FactCollector collector) {
    Evidence evidence = SourceEvidence.at(relativePath, location);
    List<String> loopIds = loopIdsFor(location, caller, relativePath, collector);
    StatementContext context = statementContext(location, caller.key());
    return new RuleFacts.CallSiteFact(
        caller.key(),
        targetKey,
        edgeKind,
        derivation,
        confidence,
        heuristicId,
        heuristicVersion,
        order,
        context.standalone(),
        context.blockId(),
        context.statementIndex(),
        context.assignedSymbols(),
        usedSymbols(location),
        loopIds,
        evidence);
  }

  static List<String> loopIdsFor(
      Node location,
      ProjectModel.FunctionEntry caller,
      String relativePath,
      FactCollector collector) {
    Node callable = enclosingCallable(location);
    List<RuleFacts.LoopFact> facts = new ArrayList<>();
    Optional<Node> cursor = location.getParentNode();
    while (cursor.isPresent() && cursor.get() != callable) {
      Node node = cursor.get();
      boolean loop =
          (isLoopNode(node) && locationWithinLoop(location, node))
              || (node instanceof LambdaExpr lambda && lambdaLoopKind(lambda) != null);
      if (loop) {
        RuleFacts.LoopFact fact = loopFact(node, caller, relativePath);
        if (fact != null) facts.add(fact);
      }
      cursor = node.getParentNode();
    }
    Collections.reverse(facts);
    List<String> ids = new ArrayList<>();
    for (RuleFacts.LoopFact fact : facts) {
      collector.addRuleLoop(fact);
      ids.add(fact.id());
    }
    return List.copyOf(ids);
  }

  private static boolean locationWithinLoop(Node location, Node loopNode) {
    if (loopNode instanceof ForEachStmt forEach) {
      return isDescendantOf(location, forEach.getBody());
    }
    if (loopNode instanceof ForStmt forStmt) {
      if (isDescendantOf(location, forStmt.getBody())) return true;
      if (forStmt.getCompare().map(c -> isDescendantOf(location, c)).orElse(false)) return true;
      return forStmt.getUpdate().stream().anyMatch(u -> isDescendantOf(location, u));
    }
    if (loopNode instanceof WhileStmt whileStmt) {
      return isDescendantOf(location, whileStmt.getBody())
          || isDescendantOf(location, whileStmt.getCondition());
    }
    if (loopNode instanceof DoStmt doStmt) {
      return isDescendantOf(location, doStmt.getBody())
          || isDescendantOf(location, doStmt.getCondition());
    }
    return false;
  }

  private static boolean isDescendantOf(Node node, Node ancestor) {
    if (node == null || ancestor == null) return false;
    Node current = node;
    while (current != null) {
      if (current == ancestor) return true;
      current = current.getParentNode().orElse(null);
    }
    return false;
  }

  private static Node enclosingCallable(Node node) {
    Optional<Node> cursor = node.getParentNode();
    while (cursor.isPresent()) {
      Node current = cursor.get();
      if (current instanceof MethodDeclaration
          || current instanceof ConstructorDeclaration
          || current instanceof CompactConstructorDeclaration) {
        return current;
      }
      if (current.getParentNode().isEmpty()) break;
      cursor = current.getParentNode();
    }
    return null;
  }

  private static void addLoop(
      Node loopNode,
      ProjectModel.FunctionEntry caller,
      String relativePath,
      FactCollector collector) {
    RuleFacts.LoopFact fact = loopFact(loopNode, caller, relativePath);
    if (fact != null) collector.addRuleLoop(fact);
  }

  private static RuleFacts.LoopFact loopFact(
      Node loopNode, ProjectModel.FunctionEntry caller, String relativePath) {
    String kind;
    if (loopNode instanceof ForEachStmt) {
      kind = "foreach";
    } else if (loopNode instanceof ForStmt) {
      kind = "for";
    } else if (loopNode instanceof WhileStmt) {
      kind = "while";
    } else if (loopNode instanceof DoStmt) {
      kind = "do";
    } else if (loopNode instanceof LambdaExpr lambda) {
      kind = lambdaLoopKind(lambda);
      if (kind == null) return null;
    } else {
      return null;
    }
    String id = loopId(caller.key(), loopNode);
    return new RuleFacts.LoopFact(
        id,
        caller.key(),
        kind,
        iteratesCollection(loopNode, kind),
        SourceEvidence.at(relativePath, loopNode));
  }

  static void emitAssociationsAndAccesses(
      TypeIndex index, ProjectModel model, FactCollector collector) {
    Map<String, Map<String, AssociationInfo>> associations = new TreeMap<>();
    for (TypeIndex.TypeInfo type : index.all()) {
      TypeDeclaration<?> declaration = type.declaration();
      for (BodyDeclaration<?> member : declaration.getMembers()) {
        if (!(member instanceof FieldDeclaration field) || field.isStatic()) continue;
        for (VariableDeclarator variable : field.getVariables()) {
          String relation = null;
          AnnotationExpr annotation = null;
          for (String candidate : List.of("OneToMany", "ManyToMany", "ManyToOne", "OneToOne")) {
            Optional<AnnotationExpr> found =
                AnnotationSupport.find(field.getAnnotations(), candidate);
            if (found.isPresent()) {
              relation = candidate;
              annotation = found.get();
              break;
            }
          }
          if (annotation == null || relation == null) continue;
          boolean fetchExplicit = false;
          String fetch = defaultFetch(relation);
          List<Expression> fetchExpressions =
              AnnotationSupport.attributeExpressions(annotation, "fetch");
          if (!fetchExpressions.isEmpty()) {
            Optional<String> parsed = parseFetch(fetchExpressions.get(0));
            if (parsed.isPresent()) {
              fetch = parsed.get();
              fetchExplicit = true;
            }
          }
          String targetType = associationTargetType(variable.getType());
          if (targetType.isEmpty()) continue;
          String ownerTypeKey = KeyFactory.typeKey(type.fqn());
          Evidence evidence = SourceEvidence.at(type.relativePath(), field);
          collector.addRuleAssociation(
              new RuleFacts.AssociationFact(
                  ownerTypeKey,
                  TextSafety.sanitize(type.fqn(), 300),
                  variable.getNameAsString(),
                  targetType,
                  relation,
                  fetch,
                  fetchExplicit,
                  evidence));
          associations
              .computeIfAbsent(type.fqn(), ignored -> new TreeMap<>())
              .put(
                  variable.getNameAsString(),
                  new AssociationInfo(ownerTypeKey, variable.getNameAsString(), fetch));
        }
      }
    }

    for (TypeIndex.TypeInfo type : index.all()) {
      TypeDeclaration<?> declaration = type.declaration();
      for (BodyDeclaration<?> member : declaration.getMembers()) {
        Optional<ProjectModel.FunctionEntry> callerOpt = model.functionByAst(member);
        if (callerOpt.isEmpty()) continue;
        ProjectModel.FunctionEntry caller = callerOpt.get();
        List<Node> candidates = new ArrayList<>();
        for (MethodCallExpr call : member.findAll(MethodCallExpr.class)) {
          if (!insideNestedType(call, member)) candidates.add(call);
        }
        for (FieldAccessExpr access : member.findAll(FieldAccessExpr.class)) {
          if (!insideNestedType(access, member)) candidates.add(access);
        }
        for (Node candidate : candidates) {
          Optional<AssociationInfo> match =
              matchAssociation(model, type, member, candidate, associations);
          if (match.isEmpty()) continue;
          AssociationInfo association = match.get();
          String relativePath = type.relativePath();
          List<String> loopIds = loopIdsFor(candidate, caller, relativePath, collector);
          collector.addRuleAssociationAccess(
              new RuleFacts.AssociationAccessFact(
                  caller.key(),
                  association.ownerTypeKey(),
                  association.fieldName(),
                  association.fetch(),
                  loopIds,
                  SourceEvidence.at(relativePath, candidate)));
        }
      }
    }
  }

  private static Optional<AssociationInfo> matchAssociation(
      ProjectModel model,
      TypeIndex.TypeInfo callerType,
      Node callable,
      Node candidate,
      Map<String, Map<String, AssociationInfo>> associations) {
    if (candidate instanceof FieldAccessExpr access) {
      Optional<String> ownerFqn = receiverFqn(model, callerType, callable, access.getScope());
      if (ownerFqn.isEmpty()) return Optional.empty();
      Map<String, AssociationInfo> fields = associations.get(ownerFqn.get());
      if (fields == null) return Optional.empty();
      return Optional.ofNullable(fields.get(access.getNameAsString()));
    }
    if (candidate instanceof MethodCallExpr call && call.getArguments().isEmpty()) {
      Optional<String> ownerFqn =
          receiverFqn(model, callerType, callable, call.getScope().orElse(null));
      if (ownerFqn.isEmpty()) return Optional.empty();
      Map<String, AssociationInfo> fields = associations.get(ownerFqn.get());
      if (fields == null) return Optional.empty();
      String name = call.getNameAsString();
      for (AssociationInfo info : fields.values()) {
        String capitalized =
            info.fieldName().isEmpty()
                ? info.fieldName()
                : Character.toUpperCase(info.fieldName().charAt(0))
                    + info.fieldName().substring(1);
        if (name.equals("get" + capitalized) || name.equals("is" + capitalized)) {
          return Optional.of(info);
        }
      }
    }
    return Optional.empty();
  }

  private static Optional<String> receiverFqn(
      ProjectModel model,
      TypeIndex.TypeInfo callerType,
      Node callable,
      Expression scope) {
    if (scope == null) return Optional.of(callerType.fqn());
    Expression expression = unwrapSimple(scope);
    if (expression instanceof ThisExpr) return Optional.of(callerType.fqn());
    if (expression instanceof NameExpr nameExpr) {
      Optional<Type> type =
          JavaAstSupport.findVariableType(
              model, callerType.fqn(), callable, nameExpr.getNameAsString());
      if (type.isPresent()) return resolveTypeFqn(model, type.get(), callerType);
      return lambdaParameterFqn(
          model, callerType, callable, expression, nameExpr.getNameAsString());
    }
    if (expression instanceof FieldAccessExpr access
        && access.getScope() instanceof ThisExpr) {
      Optional<JavaAstSupport.FieldInfo> field =
          JavaAstSupport.findField(model, callerType.fqn(), access.getNameAsString());
      if (field.isPresent()) {
        return resolveTypeFqn(
            model, field.get().variable().getType(), field.get().declaringType());
      }
    }
    if (expression instanceof ObjectCreationExpr creation) {
      TypeIndex.Resolution resolution = model.index.resolve(creation.getType(), callerType);
      if (resolution instanceof TypeIndex.Resolved resolved) return Optional.of(resolved.fqn());
    }
    return Optional.empty();
  }

  private static Optional<String> lambdaParameterFqn(
      ProjectModel model,
      TypeIndex.TypeInfo callerType,
      Node callable,
      Node node,
      String name) {
    Optional<Node> cursor = Optional.of(node);
    while (cursor.isPresent()) {
      Node current = cursor.get();
      if (current instanceof LambdaExpr lambda) {
        for (var parameter : lambda.getParameters()) {
          if (!parameter.getNameAsString().equals(name)) continue;
          if (!parameter.getType().isVarType()) {
            Optional<String> resolved = resolveTypeFqn(model, parameter.getType(), callerType);
            if (resolved.isPresent()) return resolved;
          }
          return inferLambdaElementFqn(model, callerType, callable, lambda);
        }
        return Optional.empty();
      }
      cursor = current.getParentNode();
    }
    return Optional.empty();
  }

  private static Optional<String> inferLambdaElementFqn(
      ProjectModel model, TypeIndex.TypeInfo callerType, Node callable, LambdaExpr lambda) {
    Node parent = lambda.getParentNode().orElse(null);
    if (!(parent instanceof MethodCallExpr call)) return Optional.empty();
    if (!STREAM_METHODS.contains(call.getNameAsString())
        && !"removeIf".equals(call.getNameAsString())) {
      return Optional.empty();
    }
    if (call.getScope().isEmpty()) return Optional.empty();
    Optional<Type> sourceType =
        expressionType(model, callerType, callable, call.getScope().get());
    if (sourceType.isEmpty()) return Optional.empty();
    return elementTypeFqn(model, sourceType.get(), callerType);
  }

  private static Optional<Type> expressionType(
      ProjectModel model, TypeIndex.TypeInfo callerType, Node callable, Expression expression) {
    Expression expr = unwrapSimple(expression);
    if (expr instanceof NameExpr nameExpr) {
      return JavaAstSupport.findVariableType(
          model, callerType.fqn(), callable, nameExpr.getNameAsString());
    }
    if (expr instanceof FieldAccessExpr access && access.getScope() instanceof ThisExpr) {
      return JavaAstSupport.findField(model, callerType.fqn(), access.getNameAsString())
          .map(field -> field.variable().getType());
    }
    if (expr instanceof MethodCallExpr call
        && call.getScope().isPresent()
        && (call.getNameAsString().equals("stream")
            || call.getNameAsString().equals("parallelStream"))) {
      return expressionType(model, callerType, callable, call.getScope().get());
    }
    return Optional.empty();
  }

  private static Optional<String> elementTypeFqn(
      ProjectModel model, Type type, TypeIndex.TypeInfo context) {
    if (type instanceof ArrayType array) {
      return resolveTypeFqn(model, array.getComponentType(), context);
    }
    if (type instanceof ClassOrInterfaceType cit
        && cit.getTypeArguments().isPresent()
        && !cit.getTypeArguments().get().isEmpty()) {
      return resolveTypeFqn(model, cit.getTypeArguments().get().get(0), context);
    }
    return Optional.empty();
  }

  private static Optional<String> resolveTypeFqn(
      ProjectModel model, Type type, TypeIndex.TypeInfo context) {
    if (type instanceof ClassOrInterfaceType cit) {
      TypeIndex.Resolution resolution = model.index.resolve(cit, context);
      if (resolution instanceof TypeIndex.Resolved resolved) return Optional.of(resolved.fqn());
    }
    return Optional.empty();
  }

  private static boolean insideNestedType(Node node, Node member) {
    Optional<Node> parent = node.getParentNode();
    while (parent.isPresent() && parent.get() != member) {
      if (parent.get() instanceof TypeDeclaration<?>) return true;
      parent = parent.get().getParentNode();
    }
    return false;
  }

  private static String defaultFetch(String relation) {
    return relation.equals("OneToMany") || relation.equals("ManyToMany") ? "LAZY" : "EAGER";
  }

  private static Optional<String> parseFetch(Expression expression) {
    Expression expr = unwrapSimple(expression);
    String name = null;
    if (expr instanceof FieldAccessExpr access) {
      name = access.getNameAsString();
    } else if (expr instanceof NameExpr nameExpr) {
      name = nameExpr.getNameAsString();
    }
    if ("LAZY".equals(name) || "EAGER".equals(name)) return Optional.of(name);
    return Optional.empty();
  }

  private static String associationTargetType(Type type) {
    if (type instanceof ClassOrInterfaceType cit) {
      if (COLLECTION_TYPES.contains(cit.getNameAsString())
          && cit.getTypeArguments().isPresent()
          && !cit.getTypeArguments().get().isEmpty()) {
        return normalizeType(cit.getTypeArguments().get().get(0));
      }
      return normalizeType(cit);
    }
    if (type instanceof ArrayType array) {
      return normalizeType(array.getComponentType());
    }
    return normalizeType(type);
  }

  private static boolean isLoopNode(Node node) {
    return node instanceof ForEachStmt
        || node instanceof ForStmt
        || node instanceof WhileStmt
        || node instanceof DoStmt;
  }

  private static boolean iteratesCollection(Node loopNode, String kind) {
    if ("foreach".equals(kind) || "stream".equals(kind) || "foreach_call".equals(kind)) {
      return true;
    }
    for (MethodCallExpr call : loopNode.findAll(MethodCallExpr.class)) {
      String name = call.getNameAsString();
      if (name.equals("size") || name.equals("hasNext") || name.equals("iterator")) return true;
    }
    for (FieldAccessExpr access : loopNode.findAll(FieldAccessExpr.class)) {
      if (access.getNameAsString().equals("length")) return true;
    }
    return false;
  }

  private static String lambdaLoopKind(LambdaExpr lambda) {
    Optional<Node> parent = lambda.getParentNode();
    if (parent.isEmpty() || !(parent.get() instanceof MethodCallExpr call)) return null;
    String name = call.getNameAsString();
    boolean streamChain = isStreamChain(call);
    if ("forEach".equals(name)) return streamChain ? "stream" : "foreach_call";
    if (streamChain && STREAM_METHODS.contains(name)) return "stream";
    return null;
  }

  private static boolean isStreamChain(MethodCallExpr call) {
    Optional<Expression> scope = call.getScope();
    int guard = 0;
    while (scope.isPresent() && guard++ < 32) {
      Expression expression = unwrapSimple(scope.get());
      if (!(expression instanceof MethodCallExpr methodCall)) return false;
      String name = methodCall.getNameAsString();
      if (name.equals("stream") || name.equals("parallelStream")) return true;
      scope = methodCall.getScope();
    }
    return false;
  }

  static String loopId(String functionKey, Node node) {
    int line = node.getRange().map(r -> r.begin.line).orElse(0);
    int column = node.getRange().map(r -> r.begin.column).orElse(0);
    return "loop:" + KeyFactory.sha256Hex(functionKey + ":" + line + ":" + column).substring(0, 16);
  }

  private static StatementContext statementContext(Node location, String callerKey) {
    Statement statement = null;
    Optional<Node> cursor = location.getParentNode();
    while (cursor.isPresent()) {
      Node current = cursor.get();
      if (current instanceof Statement currentStatement) {
        statement = currentStatement;
        break;
      }
      cursor = current.getParentNode();
    }
    BlockStmt directBlock = null;
    int statementIndex = 0;
    boolean direct = false;
    if (statement != null
        && statement.getParentNode().isPresent()
        && statement.getParentNode().get() instanceof BlockStmt block) {
      directBlock = block;
      statementIndex = Math.max(0, block.getStatements().indexOf(statement));
      direct = true;
    }
    BlockStmt block = directBlock;
    if (block == null) {
      cursor = location.getParentNode();
      while (cursor.isPresent()) {
        Node current = cursor.get();
        if (current instanceof BlockStmt found) {
          block = found;
          break;
        }
        cursor = current.getParentNode();
      }
    }
    String blockId = blockId(callerKey, block);
    boolean standalone = false;
    List<String> assigned = new ArrayList<>();
    if (direct && statement instanceof ExpressionStmt expressionStatement) {
      Expression expression = unwrapSimple(expressionStatement.getExpression());
      if (expression == location) {
        standalone = true;
      } else if (expression instanceof VariableDeclarationExpr declaration
          && declaration.getVariables().size() == 1) {
        com.github.javaparser.ast.body.VariableDeclarator variable =
            declaration.getVariable(0);
        Expression initializer =
            variable.getInitializer().map(RuleFactSupport::unwrapSimple).orElse(null);
        if (initializer == location) {
          standalone = true;
          assigned.add(variable.getNameAsString());
        }
      } else if (expression instanceof AssignExpr assignment) {
        Expression value = unwrapSimple(assignment.getValue());
        if (value == location) {
          standalone = true;
          String target = assignedTarget(assignment.getTarget());
          if (target != null) assigned.add(target);
        }
      }
    }
    List<String> symbols = assigned.stream().distinct().sorted().limit(64).toList();
    return new StatementContext(standalone, blockId, statementIndex, symbols);
  }

  private static String assignedTarget(Expression target) {
    Expression value = unwrapSimple(target);
    if (value instanceof NameExpr nameExpr) return nameExpr.getNameAsString();
    if (value instanceof FieldAccessExpr access) return access.getNameAsString();
    return null;
  }

  private static String blockId(String callerKey, BlockStmt block) {
    int line = block == null ? 0 : block.getRange().map(r -> r.begin.line).orElse(0);
    int column = block == null ? 0 : block.getRange().map(r -> r.begin.column).orElse(0);
    return "block:"
        + KeyFactory.sha256Hex(callerKey + ":" + line + ":" + column).substring(0, 16);
  }

  private static List<String> usedSymbols(Node location) {
    TreeSet<String> names = new TreeSet<>();
    if (location instanceof MethodCallExpr call) {
      call.getScope().ifPresent(scope -> scope.findAll(NameExpr.class).forEach(name -> names.add(name.getNameAsString())));
      for (Expression argument : call.getArguments()) {
        argument.findAll(NameExpr.class).forEach(name -> names.add(name.getNameAsString()));
      }
    } else if (location instanceof ObjectCreationExpr creation) {
      for (Expression argument : creation.getArguments()) {
        argument.findAll(NameExpr.class).forEach(name -> names.add(name.getNameAsString()));
      }
    }
    List<String> result = new ArrayList<>();
    for (String name : names) {
      if (name != null && !name.isBlank()) result.add(name);
      if (result.size() >= 64) break;
    }
    return List.copyOf(result);
  }

  private static Expression unwrapSimple(Expression expression) {
    Expression current = expression;
    while (current instanceof EnclosedExpr enclosed) {
      current = enclosed.getInner();
    }
    while (current instanceof CastExpr cast) {
      current = cast.getExpression();
      while (current instanceof EnclosedExpr enclosed) current = enclosed.getInner();
    }
    return current;
  }
}
