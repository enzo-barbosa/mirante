package com.mirante.worker.java.extract;

import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.mirante.worker.java.facts.EdgeFact;
import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.KeyFactory;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Extrai injeção de dependência estrutural (campos finais/@Autowired e construtores). */
final class InjectionExtractor {

  private static final Set<String> SPRING_BEAN_ANNOTATIONS =
      Set.of(
          "RestController",
          "Controller",
          "RestControllerAdvice",
          "ControllerAdvice",
          "Service",
          "Repository",
          "Configuration",
          "Component",
          "SpringBootApplication",
          "FeignClient");

  private static final Set<String> INJECTION_ANNOTATIONS = Set.of("Autowired", "Resource", "Inject");

  private InjectionExtractor() {}

  static void extract(
      TypeIndex.TypeInfo type, TypeIndex index, FactCollector collector) {
    Set<String> annotations = simpleAnnotationNames(type.declaration().getAnnotations());
    boolean springManaged = false;
    for (String annotation : annotations) {
      if (SPRING_BEAN_ANNOTATIONS.contains(annotation)) {
        springManaged = true;
        break;
      }
    }
    if (!springManaged) return;

    TypeDeclaration<?> declaration = type.declaration();
    for (BodyDeclaration<?> member : declaration.getMembers()) {
      if (member instanceof FieldDeclaration field) {
        extractField(type, field, index, collector);
      } else if (member instanceof ConstructorDeclaration constructor) {
        extractConstructor(type, constructor, index, collector);
      }
    }
    extractUnannotatedSingleConstructor(type, index, collector);
  }

  private static void extractField(
      TypeIndex.TypeInfo type,
      FieldDeclaration field,
      TypeIndex index,
      FactCollector collector) {
    if (field.isStatic()) return;
    if (AnnotationSupport.has(field.getAnnotations(), "Value")) return;
    boolean autowired = intersects(simpleAnnotationNames(field.getAnnotations()), INJECTION_ANNOTATIONS);
    boolean finalWithoutInitializer = field.isFinal();
    for (VariableDeclarator variable : field.getVariables()) {
      boolean injected =
          autowired || (finalWithoutInitializer && variable.getInitializer().isEmpty());
      if (!injected) continue;
      if (variable.getType() instanceof ClassOrInterfaceType typeReference) {
        emitDependency(
            type,
            typeReference,
            SourceEvidence.at(type.relativePath(), typeReference),
            index,
            collector);
      }
    }
  }

  private static void extractConstructor(
      TypeIndex.TypeInfo type,
      ConstructorDeclaration constructor,
      TypeIndex index,
      FactCollector collector) {
    if (!intersects(simpleAnnotationNames(constructor.getAnnotations()), INJECTION_ANNOTATIONS)) {
      return;
    }
    extractParameters(type, constructor, index, collector);
  }

  private static void extractUnannotatedSingleConstructor(
      TypeIndex.TypeInfo type, TypeIndex index, FactCollector collector) {
    List<ConstructorDeclaration> constructors = new ArrayList<>();
    for (BodyDeclaration<?> member : type.declaration().getMembers()) {
      if (member instanceof ConstructorDeclaration constructor) constructors.add(constructor);
    }
    if (constructors.size() != 1) return;
    ConstructorDeclaration constructor = constructors.get(0);
    if (intersects(simpleAnnotationNames(constructor.getAnnotations()), INJECTION_ANNOTATIONS)) {
      return; // já extraído em extractConstructor
    }
    extractParameters(type, constructor, index, collector);
  }

  private static void extractParameters(
      TypeIndex.TypeInfo type,
      ConstructorDeclaration constructor,
      TypeIndex index,
      FactCollector collector) {
    constructor
        .getParameters()
        .forEach(
            parameter -> {
              if (AnnotationSupport.has(parameter.getAnnotations(), "Value")) return;
              if (parameter.getType() instanceof ClassOrInterfaceType typeReference) {
                emitDependency(
                    type,
                    typeReference,
                    SourceEvidence.at(type.relativePath(), typeReference),
                    index,
                    collector);
              }
            });
  }

  private static void emitDependency(
      TypeIndex.TypeInfo owner,
      ClassOrInterfaceType typeReference,
      Evidence evidence,
      TypeIndex index,
      FactCollector collector) {
    String ownerKey = KeyFactory.typeKey(owner.fqn());
    TypeIndex.Resolution resolution = index.resolve(typeReference, owner);
    Map<String, Object> attributes = new TreeMap<>();
    attributes.put("mechanism", "injection");
    if (resolution instanceof TypeIndex.Resolved resolved) {
      String edgeKey = KeyFactory.edgeKey("depends_on", ownerKey, resolved.key(), "");
      collector.addEdge(
          new EdgeFact(
              edgeKey,
              "depends_on",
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
      UnresolvedSupport.ensure(owner, unresolved, evidence, collector);
      String edgeKey = KeyFactory.edgeKey("depends_on", ownerKey, unresolved.key(), "");
      collector.addEdge(
          new EdgeFact(
              edgeKey,
              "depends_on",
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

  private static boolean intersects(Set<String> values, Set<String> candidates) {
    for (String value : values) {
      if (candidates.contains(value)) return true;
    }
    return false;
  }

  static Set<String> simpleAnnotationNames(List<AnnotationExpr> annotations) {
    Set<String> names = new HashSet<>();
    for (AnnotationExpr annotation : annotations) {
      names.add(AnnotationSupport.simpleName(annotation));
    }
    return names;
  }
}
