package com.mirante.worker.java.extract;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.Problem;
import com.github.javaparser.Range;
import com.github.javaparser.TokenRange;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.AnnotationMemberDeclaration;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.CompactConstructorDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import com.mirante.worker.java.facts.CoverageTracker;
import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.EdgeFact;
import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.KeyFactory;
import com.mirante.worker.java.facts.NodeFact;
import com.mirante.worker.java.facts.Span;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/** Extrai tipos, funções, endpoints, hierarquia, DI e mapeamento entidade→tabela do snapshot. */
public final class StructuralAnalyzer {

  private static final Set<String> CONTROLLER_ANNOTATIONS =
      Set.of("RestController", "Controller", "RestControllerAdvice", "ControllerAdvice");
  private static final Set<String> JOB_ANNOTATIONS = Set.of("Scheduled");
  private static final Set<String> LISTENER_ANNOTATIONS =
      Set.of(
          "EventListener",
          "KafkaListener",
          "RabbitListener",
          "JmsListener",
          "TransactionalEventListener",
          "StreamListener");

  private StructuralAnalyzer() {}

  public record SourceModule(
      String moduleKey, Path moduleRoot, Path sourceRoot, boolean packagingPom) {}

  private record SourceUnit(Path file, String relative, String moduleKey) {}

  public static void analyze(
      Path root,
      String moduleKey,
      List<MigrationTableReader.TableRef> tables,
      FactCollector collector,
      Map<String, ConfigAllowlistReader.ConfigValue> config,
      CoverageTracker tracker) {
    analyze(
        root,
        List.of(
            new SourceModule(
                moduleKey,
                root.toAbsolutePath().normalize(),
                root.toAbsolutePath().normalize().resolve("src/main/java"),
                false)),
        tables,
        collector,
        config,
        tracker);
  }

  public static void analyze(
      Path snapshotRoot,
      List<SourceModule> modules,
      List<MigrationTableReader.TableRef> tables,
      FactCollector collector,
      Map<String, ConfigAllowlistReader.ConfigValue> config,
      CoverageTracker tracker) {
    Path normalizedRoot = snapshotRoot.toAbsolutePath().normalize();
    List<SourceModule> orderedModules = new ArrayList<>(modules == null ? List.of() : modules);
    orderedModules.sort(
        Comparator.comparing(
            module ->
                Span.normalizeRelative(
                    normalizedRoot, module.sourceRoot().toAbsolutePath().normalize())));
    Map<String, SourceUnit> units = new TreeMap<>();
    List<Path> validSourceRoots = new ArrayList<>();
    for (SourceModule module : orderedModules) {
      Path sourceRoot = module.sourceRoot().toAbsolutePath().normalize();
      String sourceRelative = Span.normalizeRelative(normalizedRoot, sourceRoot);
      if (Files.isSymbolicLink(sourceRoot)) {
        collector.addDiagnostic(
            new DiagnosticFact(
                "FILE_SYMLINK_IGNORED",
                "warning",
                "Diretório de fontes é symlink; ignorado",
                sourceRelative,
                null,
                null,
                null,
                null,
                null));
        continue;
      }
      if (!Files.isDirectory(sourceRoot)) {
        if (!module.packagingPom()) {
          collector.addDiagnostic(
              new DiagnosticFact(
                  "JAVA_SOURCE_ROOT_NOT_FOUND",
                  "warning",
                  "Diretório src/main/java não encontrado no snapshot",
                  sourceRelative,
                  null,
                  null,
                  null,
                  null,
                  null));
        }
        continue;
      }
      validSourceRoots.add(sourceRoot);
      List<Path> entries;
      try (Stream<Path> stream = Files.walk(sourceRoot)) {
        entries =
            stream
                .sorted(
                    Comparator.comparing(
                        p -> Span.normalizeRelative(normalizedRoot, p)))
                .toList();
      } catch (Exception e) {
        collector.addDiagnostic(
            new DiagnosticFact(
                "JAVA_SOURCE_ROOT_NOT_FOUND",
                "warning",
                "Falha ao listar src/main/java: " + e.getClass().getSimpleName(),
                sourceRelative,
                null,
                null,
                null,
                null,
                null));
        continue;
      }
      for (Path entry : entries) {
        String relative = Span.normalizeRelative(normalizedRoot, entry);
        if (Files.isSymbolicLink(entry)) {
          collector.addDiagnostic(
              new DiagnosticFact(
                  "FILE_SYMLINK_IGNORED",
                  "warning",
                  "Symlink ignorado na leitura de fontes",
                  relative,
                  null,
                  null,
                  null,
                  null,
                  null));
          continue;
        }
        if (!Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)
            || !entry.getFileName().toString().endsWith(".java")) {
          continue;
        }
        units.putIfAbsent(relative, new SourceUnit(entry, relative, module.moduleKey()));
      }
    }
    if (validSourceRoots.isEmpty()) return;

    List<TypeIndex.TypeInfo> types = new ArrayList<>();
    ParserConfiguration typeSolverConfig =
        new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21);
    List<com.github.javaparser.resolution.TypeSolver> solverList = new ArrayList<>();
    solverList.add(new ReflectionTypeSolver(ReflectionTypeSolver.JRE_ONLY));
    for (Path sourceRoot : validSourceRoots) {
      solverList.add(new JavaParserTypeSolver(sourceRoot, typeSolverConfig));
    }
    CombinedTypeSolver typeSolver =
        new CombinedTypeSolver(
            e -> false,
            solverList.toArray(
                com.github.javaparser.resolution.TypeSolver[]::new));
    JavaSymbolSolver symbolSolver = new JavaSymbolSolver(typeSolver);
    ParserConfiguration configuration =
        new ParserConfiguration()
            .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21)
            .setSymbolResolver(symbolSolver);
    for (SourceUnit unit : units.values()) {
      Path entry = unit.file();
      String relative = unit.relative();
      tracker.increment(CoverageTracker.JAVA_FILES);
      String source;
      try {
        long size = Files.size(entry);
        if (size > ExtractionLimits.MAX_TEXT_FILE_BYTES) {
          Map<String, Object> details = new TreeMap<>();
          details.put("bytes", size);
          details.put("maxBytes", ExtractionLimits.MAX_TEXT_FILE_BYTES);
          collector.addDiagnostic(
              new DiagnosticFact(
                  "JAVA_FILE_TOO_LARGE",
                  "warning",
                  "Arquivo Java acima do limite de tamanho; ignorado",
                  relative,
                  null,
                  null,
                  null,
                  null,
                  details));
          continue;
        }
        source = Files.readString(entry, StandardCharsets.UTF_8);
      } catch (Exception e) {
        collector.addDiagnostic(
            new DiagnosticFact(
                "JAVA_READ_ERROR",
                "warning",
                "Falha ao ler arquivo Java: " + e.getClass().getSimpleName(),
                relative,
                null,
                null,
                null,
                null,
                null));
        continue;
      }

      ParseResult<CompilationUnit> parsed = new JavaParser(configuration).parse(source);
      if (!parsed.isSuccessful() || parsed.getResult().isEmpty()) {
        collector.addDiagnostic(parseDiagnostic(relative, parsed.getProblems()));
        continue;
      }
      CompilationUnit cu = parsed.getResult().get();
      symbolSolver.inject(cu);
      tracker.increment(CoverageTracker.JAVA_PARSED);
      String packageName =
          cu.getPackageDeclaration()
              .map(p -> p.getNameAsString())
              .orElse("");
      for (TypeDeclaration<?> declaration : cu.getTypes()) {
        collectType(
            declaration, cu, packageName, null, relative, unit.moduleKey(), types);
      }
    }

    types.sort(Comparator.comparing(TypeIndex.TypeInfo::fqn));
    TypeIndex index = new TypeIndex(types);
    ProjectModel model = new ProjectModel(index);
    Set<String> tableKeys = new TreeSet<>();
    for (MigrationTableReader.TableRef table : tables) tableKeys.add(table.key());

    for (TypeIndex.TypeInfo type : index.all()) {
      analyzeType(type, index, tableKeys, collector, model);
    }
    RuleFactSupport.emitAssociationsAndAccesses(index, model, collector);
    CallResolutionAnalyzer.run(model, config, collector, tracker);
  }

  private static DiagnosticFact parseDiagnostic(String relative, List<Problem> problems) {
    String message = "Falha de sintaxe Java";
    Integer line = null;
    Integer column = null;
    if (!problems.isEmpty()) {
      Problem first = problems.get(0);
      message = "Falha de sintaxe Java: " + TextSafety.sanitize(first.getMessage(), 160);
      Optional<TokenRange> location = first.getLocation();
      if (location.isPresent()) {
        Optional<Range> range = location.get().toRange();
        if (range.isPresent()) {
          line = Math.max(1, range.get().begin.line);
          column = Math.max(1, range.get().begin.column);
        }
      }
    }
    return new DiagnosticFact(
        "JAVA_PARSE_ERROR",
        "warning",
        message,
        relative,
        line,
        column,
        null,
        null,
        null);
  }

  private static void collectType(
      TypeDeclaration<?> declaration,
      CompilationUnit cu,
      String packageName,
      String enclosingPrefix,
      String relativePath,
      String moduleKey,
      List<TypeIndex.TypeInfo> out) {
    String simpleName = declaration.getNameAsString();
    String fqn =
        enclosingPrefix != null
            ? enclosingPrefix + "." + simpleName
            : (packageName.isEmpty() ? simpleName : packageName + "." + simpleName);
    out.add(
        new TypeIndex.TypeInfo(
            fqn, simpleName, packageName, moduleKey, relativePath, cu, declaration));
    for (BodyDeclaration<?> member : declaration.getMembers()) {
      if (member instanceof TypeDeclaration<?> nested) {
        collectType(nested, cu, packageName, fqn, relativePath, moduleKey, out);
      }
    }
  }

  private static void analyzeType(
      TypeIndex.TypeInfo type,
      TypeIndex index,
      Set<String> tableKeys,
      FactCollector collector,
      ProjectModel model) {
    TypeDeclaration<?> declaration = type.declaration();
    List<AnnotationExpr> typeAnnotationExprs = declaration.getAnnotations();
    List<String> annotations = annotationNames(typeAnnotationExprs);
    Set<String> annotationSet = new HashSet<>(annotations);
    Set<String> methodAnnotations = new HashSet<>();
    for (BodyDeclaration<?> member : declaration.getMembers()) {
      if (member instanceof MethodDeclaration method) {
        methodAnnotations.addAll(annotationNames(method.getAnnotations()));
      }
    }
    String stereotype = stereotype(annotationSet, methodAnnotations);
    String symbolKind = symbolKind(declaration);
    String typeKey = KeyFactory.typeKey(type.fqn());
    model.registerTypeMeta(type.fqn(), annotationSet, symbolKind, stereotype);

    Map<String, Object> metadata = new TreeMap<>();
    metadata.put("symbolKind", symbolKind);
    metadata.put("stereotype", stereotype);
    metadata.put("annotations", annotations);
    collector.addNode(
        new NodeFact(
            typeKey,
            "type",
            type.simpleName(),
            type.fqn(),
            "java",
            type.moduleKey(),
            null,
            "direct",
            null,
            metadata,
            List.of(SourceEvidence.at(type.relativePath(), declaration))));

    Map<MethodDeclaration, String> methodKeys = new IdentityHashMap<>();
    boolean interfaceType =
        declaration instanceof ClassOrInterfaceDeclaration cid && cid.isInterface();
    for (BodyDeclaration<?> member : declaration.getMembers()) {
      if (member instanceof MethodDeclaration method) {
        List<String> annotationsOfMember = annotationNames(method.getAnnotations());
        boolean async = isAsync(annotationsOfMember, Optional.of(method.getType()));
        ProjectModel.FunctionEntry function =
            emitFunction(
                type,
                typeKey,
                method.getNameAsString(),
                method.getParameters(),
                visibility(method.isPrivate(), method.isProtected(), method.isPublic(), interfaceType),
                method.isStatic(),
                false,
                async,
                annotationsOfMember,
                SourceEvidence.at(type.relativePath(), method),
                method,
                model,
                collector);
        methodKeys.put(method, function.key());
        RuleFactSupport.emitFunctionFact(
            collector,
            function,
            method.getType(),
            RuleFactSupport.transactionalState(method.getAnnotations(), typeAnnotationExprs),
            async);
        RuleFactSupport.emitAllLoops(method, function, type.relativePath(), collector);
      } else if (member instanceof ConstructorDeclaration constructor) {
        List<String> annotationsOfMember = annotationNames(constructor.getAnnotations());
        ProjectModel.FunctionEntry function =
            emitFunction(
                type,
                typeKey,
                constructor.getNameAsString(),
                constructor.getParameters(),
                visibility(
                    constructor.isPrivate(),
                    constructor.isProtected(),
                    constructor.isPublic(),
                    false),
                false,
                true,
                isAsync(annotationsOfMember, Optional.empty()),
                annotationsOfMember,
                SourceEvidence.at(type.relativePath(), constructor),
                constructor,
                model,
                collector);
        RuleFactSupport.emitAllLoops(constructor, function, type.relativePath(), collector);
      } else if (member instanceof CompactConstructorDeclaration compact
          && declaration instanceof RecordDeclaration record) {
        List<String> annotationsOfMember = annotationNames(compact.getAnnotations());
        ProjectModel.FunctionEntry function =
            emitFunction(
                type,
                typeKey,
                type.simpleName(),
                record.getParameters(),
                visibility(
                    declaration.isPrivate(),
                    declaration.isProtected(),
                    declaration.isPublic(),
                    false),
                false,
                true,
                false,
                annotationsOfMember,
                SourceEvidence.at(type.relativePath(), compact),
                compact,
                model,
                collector);
        RuleFactSupport.emitAllLoops(compact, function, type.relativePath(), collector);
      } else if (member instanceof AnnotationMemberDeclaration annotationMember) {
        List<String> annotationsOfMember = annotationNames(annotationMember.getAnnotations());
        ProjectModel.FunctionEntry function =
            emitFunction(
                type,
                typeKey,
                annotationMember.getNameAsString(),
                List.of(),
                "public",
                false,
                false,
                false,
                annotationsOfMember,
                SourceEvidence.at(type.relativePath(), annotationMember),
                annotationMember,
                model,
                collector);
        RuleFactSupport.emitFunctionFact(
            collector,
            function,
            annotationMember.getType(),
            new RuleFactSupport.TransactionalState(false, false),
            false);
      }
    }

    emitHierarchy(type, index, collector);
    InjectionExtractor.extract(type, index, collector);
    if (annotationSet.contains("Entity")) {
      EntityMappingExtractor.extract(type, tableKeys, collector)
          .ifPresent(tableKey -> model.registerEntityTable(type.fqn(), tableKey));
    }
    EndpointExtractor.extract(type, methodKeys, collector);
  }

  private static ProjectModel.FunctionEntry emitFunction(
      TypeIndex.TypeInfo type,
      String typeKey,
      String name,
      List<Parameter> parameters,
      String visibility,
      boolean isStatic,
      boolean isConstructor,
      boolean async,
      List<String> annotations,
      Evidence evidence,
      com.github.javaparser.ast.Node astNode,
      ProjectModel model,
      FactCollector collector) {
    List<String> parameterTypes = parameterTypes(parameters);
    String paramTypes = String.join(", ", parameterTypes);
    boolean varArgs = parameters.stream().anyMatch(Parameter::isVarArgs);
    String signature = name + "(" + paramTypes + ")";
    String key = KeyFactory.functionKey(type.fqn(), name, paramTypes);
    ProjectModel.FunctionEntry entry =
        new ProjectModel.FunctionEntry(
            key,
            type.fqn(),
            name,
            signature,
            paramTypes,
            parameterTypes,
            parameters.size(),
            varArgs,
            isConstructor,
            isStatic,
            async,
            false,
            null,
            null,
            Set.copyOf(annotations));
    Map<String, Object> metadata = new TreeMap<>();
    metadata.put("ownerKey", typeKey);
    metadata.put("signature", signature);
    metadata.put("visibility", visibility);
    metadata.put("isStatic", isStatic);
    metadata.put("isConstructor", isConstructor);
    metadata.put("annotations", annotations);
    collector.addNode(
        new NodeFact(
            key,
            "function",
            name,
            type.fqn() + "#" + signature,
            "java",
            type.moduleKey(),
            typeKey,
            "direct",
            null,
            metadata,
            List.of(evidence)));
    model.registerFunction(entry, astNode);
    return entry;
  }

  private static List<String> parameterTypes(List<Parameter> parameters) {
    List<String> types = new ArrayList<>(parameters.size());
    for (Parameter parameter : parameters) {
      String text = parameter.getType().asString();
      if (parameter.isVarArgs()) text = text + "...";
      types.add(text);
    }
    return types;
  }

  private static boolean isAsync(List<String> annotations, Optional<Type> returnType) {
    if (annotations.contains("Async")) return true;
    if (returnType.isPresent()) {
      String simple = JavaAstSupport.simpleTypeName(returnType.get());
      return simple.equals("CompletableFuture")
          || simple.equals("CompletionStage")
          || simple.equals("Future");
    }
    return false;
  }

  private static String visibility(
      boolean isPrivate, boolean isProtected, boolean isPublic, boolean defaultPublic) {
    if (isPrivate) return "private";
    if (isProtected) return "protected";
    if (isPublic || defaultPublic) return "public";
    return "package-private";
  }

  private static String symbolKind(TypeDeclaration<?> declaration) {
    if (declaration instanceof ClassOrInterfaceDeclaration cid) {
      return cid.isInterface() ? "interface" : "class";
    }
    if (declaration instanceof EnumDeclaration) return "enum";
    if (declaration instanceof RecordDeclaration) return "record";
    if (declaration instanceof AnnotationDeclaration) return "annotation";
    return "class";
  }

  private static String stereotype(Set<String> annotations, Set<String> methodAnnotations) {
    for (String annotation : annotations) {
      if (CONTROLLER_ANNOTATIONS.contains(annotation)) return "controller";
    }
    if (annotations.contains("Repository")) return "repository";
    if (annotations.contains("Service")) return "service";
    if (annotations.contains("Configuration") || annotations.contains("SpringBootApplication")) {
      return "configuration";
    }
    if (annotations.contains("FeignClient")) return "client";
    if (annotations.contains("Entity")) return "entity";
    for (String annotation : methodAnnotations) {
      if (JOB_ANNOTATIONS.contains(annotation)) return "job";
    }
    for (String annotation : methodAnnotations) {
      if (LISTENER_ANNOTATIONS.contains(annotation)) return "listener";
    }
    return "unknown";
  }

  private static void emitHierarchy(
      TypeIndex.TypeInfo type, TypeIndex index, FactCollector collector) {
    TypeDeclaration<?> declaration = type.declaration();
    if (declaration instanceof ClassOrInterfaceDeclaration cid) {
      for (ClassOrInterfaceType extended : cid.getExtendedTypes()) {
        emitHierarchyEdge(type, extended, "extends", index, collector);
      }
      for (ClassOrInterfaceType implemented : cid.getImplementedTypes()) {
        emitHierarchyEdge(type, implemented, "implements", index, collector);
      }
    } else if (declaration instanceof EnumDeclaration enumDeclaration) {
      for (ClassOrInterfaceType implemented : enumDeclaration.getImplementedTypes()) {
        emitHierarchyEdge(type, implemented, "implements", index, collector);
      }
    } else if (declaration instanceof RecordDeclaration record) {
      for (ClassOrInterfaceType implemented : record.getImplementedTypes()) {
        emitHierarchyEdge(type, implemented, "implements", index, collector);
      }
    }
  }

  private static void emitHierarchyEdge(
      TypeIndex.TypeInfo type,
      ClassOrInterfaceType target,
      String kind,
      TypeIndex index,
      FactCollector collector) {
    String ownerKey = KeyFactory.typeKey(type.fqn());
    Evidence evidence = SourceEvidence.at(type.relativePath(), target);
    TypeIndex.Resolution resolution = index.resolve(target, type);
    Map<String, Object> attributes = new TreeMap<>();
    if (resolution instanceof TypeIndex.Resolved resolved) {
      String edgeKey = KeyFactory.edgeKey(kind, ownerKey, resolved.key(), "");
      collector.addEdge(
          new EdgeFact(
              edgeKey,
              kind,
              ownerKey,
              resolved.key(),
              "",
              "resolved",
              null,
              null,
              null,
              attributes,
              List.of(evidence)));
    } else if (resolution instanceof TypeIndex.Unresolved unresolved) {
      UnresolvedSupport.ensure(type, unresolved, evidence, collector);
      String edgeKey = KeyFactory.edgeKey(kind, ownerKey, unresolved.key(), "");
      collector.addEdge(
          new EdgeFact(
              edgeKey,
              kind,
              ownerKey,
              unresolved.key(),
              "",
              "direct",
              null,
              null,
              null,
              attributes,
              List.of(evidence)));
    }
  }

  private static List<String> annotationNames(List<AnnotationExpr> annotations) {
    TreeSet<String> names = new TreeSet<>();
    for (AnnotationExpr annotation : annotations) {
      names.add(AnnotationSupport.simpleName(annotation));
    }
    return List.copyOf(names);
  }
}
