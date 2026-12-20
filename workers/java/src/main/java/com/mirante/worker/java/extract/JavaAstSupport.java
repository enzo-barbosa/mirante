package com.mirante.worker.java.extract;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.CompactConstructorDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.type.ArrayType;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.PrimitiveType;
import com.github.javaparser.ast.type.Type;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Utilitários AST determinísticos para campos, variáveis, tipos e receptores. */
final class JavaAstSupport {

  private JavaAstSupport() {}

  record FieldInfo(
      TypeIndex.TypeInfo declaringType, FieldDeclaration field, VariableDeclarator variable) {}

  record ReceiverType(String projectFqn, String simpleName, String identity) {
    boolean isProject() {
      return projectFqn != null;
    }

    static ReceiverType unknown() {
      return new ReceiverType(null, "", "");
    }
  }

  static Optional<FieldInfo> findField(ProjectModel model, String ownerFqn, String name) {
    return findField(model, ownerFqn, name, new HashSet<>());
  }

  private static Optional<FieldInfo> findField(
      ProjectModel model, String ownerFqn, String name, Set<String> visited) {
    if (ownerFqn == null || !visited.add(ownerFqn)) return Optional.empty();
    Optional<TypeIndex.TypeInfo> typeOpt = model.index.find(ownerFqn);
    if (typeOpt.isEmpty()) return Optional.empty();
    TypeIndex.TypeInfo type = typeOpt.get();
    TypeDeclaration<?> declaration = type.declaration();
    for (com.github.javaparser.ast.body.BodyDeclaration<?> member : declaration.getMembers()) {
      if (member instanceof FieldDeclaration field) {
        for (VariableDeclarator variable : field.getVariables()) {
          if (variable.getNameAsString().equals(name)) {
            return Optional.of(new FieldInfo(type, field, variable));
          }
        }
      }
    }
    for (TypeIndex.TypeInfo parent : superTypes(model, type)) {
      Optional<FieldInfo> found = findField(model, parent.fqn(), name, visited);
      if (found.isPresent()) return found;
    }
    return Optional.empty();
  }

  static List<TypeIndex.TypeInfo> superTypes(ProjectModel model, TypeIndex.TypeInfo type) {
    List<TypeIndex.TypeInfo> result = new ArrayList<>();
    Set<String> visited = new HashSet<>();
    List<TypeIndex.TypeInfo> queue = new ArrayList<>();
    queue.add(type);
    visited.add(type.fqn());
    for (int i = 0; i < queue.size(); i++) {
      TypeDeclaration<?> declaration = queue.get(i).declaration();
      List<ClassOrInterfaceType> references = new ArrayList<>();
      if (declaration instanceof ClassOrInterfaceDeclaration cid) {
        references.addAll(cid.getExtendedTypes());
        references.addAll(cid.getImplementedTypes());
      } else if (declaration instanceof com.github.javaparser.ast.body.EnumDeclaration enumDecl) {
        references.addAll(enumDecl.getImplementedTypes());
      } else if (declaration instanceof com.github.javaparser.ast.body.RecordDeclaration record) {
        references.addAll(record.getImplementedTypes());
      }
      for (ClassOrInterfaceType reference : references) {
        TypeIndex.Resolution resolution = model.index.resolve(reference, queue.get(i));
        if (resolution instanceof TypeIndex.Resolved resolved && visited.add(resolved.fqn())) {
          Optional<TypeIndex.TypeInfo> parent = model.index.find(resolved.fqn());
          if (parent.isPresent()) {
            result.add(parent.get());
            queue.add(parent.get());
          }
        }
      }
    }
    return result;
  }

  static Optional<VariableDeclarator> findLocal(Node callable, String name) {
    if (callable == null) return Optional.empty();
    List<VariableDeclarator> locals = new ArrayList<>(callable.findAll(VariableDeclarator.class));
    locals.sort(
        Comparator.comparingInt(
                (VariableDeclarator v) -> v.getRange().map(r -> r.begin.line).orElse(0))
            .thenComparingInt(v -> v.getRange().map(r -> r.begin.column).orElse(0))
            .thenComparing(VariableDeclarator::getNameAsString));
    for (VariableDeclarator local : locals) {
      if (local.getNameAsString().equals(name)) return Optional.of(local);
    }
    return Optional.empty();
  }

  static Optional<Parameter> findParameter(Node callable, String name) {
    List<Parameter> parameters = new ArrayList<>();
    if (callable instanceof MethodDeclaration method) {
      parameters.addAll(method.getParameters());
    } else if (callable instanceof ConstructorDeclaration constructor) {
      parameters.addAll(constructor.getParameters());
    } else if (callable instanceof CompactConstructorDeclaration) {
      return Optional.empty();
    }
    for (Parameter parameter : parameters) {
      if (parameter.getNameAsString().equals(name)) return Optional.of(parameter);
    }
    return Optional.empty();
  }

  static Optional<Type> findVariableType(
      ProjectModel model, String ownerFqn, Node callable, String name) {
    Optional<Parameter> parameter = findParameter(callable, name);
    if (parameter.isPresent()) return Optional.of(parameter.get().getType());
    Optional<VariableDeclarator> local = findLocal(callable, name);
    if (local.isPresent()) return Optional.of(local.get().getType());
    return findField(model, ownerFqn, name).map(field -> field.variable().getType());
  }

  static ReceiverType receiverTypeFromAst(
      ProjectModel model, Type type, TypeIndex.TypeInfo context) {
    if (type instanceof ClassOrInterfaceType cit) {
      TypeIndex.Resolution resolution = model.index.resolve(cit, context);
      if (resolution instanceof TypeIndex.Resolved resolved) {
        String simple = cit.getNameAsString();
        return new ReceiverType(resolved.fqn(), simple, resolved.fqn());
      }
      if (resolution instanceof TypeIndex.Unresolved unresolved) {
        String identity =
            unresolved.qualifiedName() != null ? unresolved.qualifiedName() : unresolved.name();
        return new ReceiverType(null, cit.getNameAsString(), identity);
      }
    }
    String simple = simpleTypeName(type);
    return new ReceiverType(null, simple, simple);
  }

  static String simpleTypeName(Type type) {
    if (type instanceof ClassOrInterfaceType cit) return cit.getNameAsString();
    if (type instanceof ArrayType array) return simpleTypeName(array.getComponentType()) + "[]";
    if (type instanceof PrimitiveType primitive) return primitive.asString();
    String text = type.asString();
    int generic = text.indexOf('<');
    if (generic >= 0) text = text.substring(0, generic);
    int dot = text.lastIndexOf('.');
    return dot >= 0 ? text.substring(dot + 1) : text;
  }

  static Expression unwrap(Expression expression) {
    Expression current = expression;
    while (current instanceof EnclosedExpr enclosed) current = enclosed.getInner();
    return current;
  }
}
