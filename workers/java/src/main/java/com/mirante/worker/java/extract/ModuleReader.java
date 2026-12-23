package com.mirante.worker.java.extract;

import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.KeyFactory;
import com.mirante.worker.java.facts.NodeFact;
import com.mirante.worker.java.facts.Span;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

/** Descobre projetos Maven no snapshot e emite um nó de módulo por POM (XML sem DTD/XXE). */
public final class ModuleReader {

  public static final int MAX_MAVEN_MODULES = 50;
  public static final int MAX_SCAN_DEPTH = 16;
  private static final Set<String> IGNORED_DIRECTORIES =
      Set.of(
          "target",
          ".git",
          "node_modules",
          "dist",
          "build",
          "coverage",
          "out",
          ".idea",
          ".gradle",
          "data",
          "test",
          "tests",
          "__tests__",
          "fixtures",
          "__fixtures__",
          "e2e",
          "playwright");

  private ModuleReader() {}

  public record MavenModule(String key, NodeFact node, Path root, boolean packagingPom) {}

  private record ParsedPom(String key, NodeFact node, boolean packagingPom) {}

  /** Mantém a leitura direta do pom.xml da raiz para compatibilidade com chamadas/testes antigos. */
  public static Optional<NodeFact> read(Path root, FactCollector collector) {
    Path normalizedRoot = root.toAbsolutePath().normalize();
    Path pom = normalizedRoot.resolve("pom.xml");
    if (!Files.isSymbolicLink(pom) && !Files.isRegularFile(pom, LinkOption.NOFOLLOW_LINKS)) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "POM_NOT_FOUND",
              "warning",
              "pom.xml não encontrado no snapshot",
              "pom.xml",
              null,
              null,
              null,
              null,
              null));
      return Optional.empty();
    }
    return parsePom(pom, "pom.xml", collector).map(ParsedPom::node);
  }

  /** Descobre todos os pom.xml regulares/symlink do snapshot em ordem determinística de caminho. */
  public static List<MavenModule> discover(Path snapshotRoot, FactCollector collector) {
    Path normalizedRoot = snapshotRoot.toAbsolutePath().normalize();
    List<Path> poms = new ArrayList<>();
    collectPoms(normalizedRoot, normalizedRoot, 0, poms);
    poms.sort(Comparator.comparing(p -> Span.normalizeRelative(normalizedRoot, p)));
    if (poms.isEmpty()) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "POM_NOT_FOUND",
              "warning",
              "pom.xml não encontrado no snapshot",
              "pom.xml",
              null,
              null,
              null,
              null,
              null));
      return List.of();
    }
    if (poms.size() > MAX_MAVEN_MODULES) {
      Map<String, Object> details = new TreeMap<>();
      details.put("maxModules", MAX_MAVEN_MODULES);
      details.put("found", poms.size());
      collector.addDiagnostic(
          new DiagnosticFact(
              "MAVEN_MODULE_LIMIT_EXCEEDED",
              "warning",
              "Limite de módulos Maven excedido; POMs extras ignorados",
              null,
              null,
              null,
              null,
              null,
              details));
      poms = new ArrayList<>(poms.subList(0, MAX_MAVEN_MODULES));
    }
    List<MavenModule> modules = new ArrayList<>();
    Set<String> seenKeys = new HashSet<>();
    for (Path pom : poms) {
      String relativePom = Span.normalizeRelative(normalizedRoot, pom);
      Optional<ParsedPom> parsed = parsePom(pom, relativePom, collector);
      if (parsed.isEmpty()) continue;
      ParsedPom value = parsed.get();
      if (!seenKeys.add(value.key())) {
        collector.addDiagnostic(
            new DiagnosticFact(
                "MAVEN_MODULE_DUPLICATE",
                "warning",
                "Módulo Maven duplicado (mesmas coordenadas); POM posterior ignorado",
                relativePom,
                null,
                null,
                null,
                null,
                null));
        continue;
      }
      modules.add(new MavenModule(value.key(), value.node(), pom.getParent(), value.packagingPom()));
    }
    return List.copyOf(modules);
  }

  private static void collectPoms(
      Path root, Path directory, int depth, List<Path> poms) {
    if (depth > MAX_SCAN_DEPTH) return;
    List<Path> entries;
    try (Stream<Path> stream = Files.list(directory)) {
      entries =
          stream
              .sorted(
                  Comparator.comparing(
                      path -> Span.normalizeRelative(root, path)))
              .toList();
    } catch (Exception e) {
      return;
    }
    for (Path entry : entries) {
      String name = entry.getFileName().toString();
      if (Files.isSymbolicLink(entry)) {
        if ("pom.xml".equals(name)) poms.add(entry);
        continue;
      }
      if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
        if (!IGNORED_DIRECTORIES.contains(name)) {
          collectPoms(root, entry, depth + 1, poms);
        }
        continue;
      }
      if ("pom.xml".equals(name) && Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
        poms.add(entry);
      }
    }
  }

  private static Optional<ParsedPom> parsePom(
      Path pom, String relativePom, FactCollector collector) {
    if (Files.isSymbolicLink(pom)) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "FILE_SYMLINK_IGNORED",
              "warning",
              "pom.xml é symlink; ignorado",
              relativePom,
              null,
              null,
              null,
              null,
              null));
      return Optional.empty();
    }
    if (!Files.isRegularFile(pom, LinkOption.NOFOLLOW_LINKS)) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "POM_NOT_FOUND",
              "warning",
              "pom.xml não encontrado no snapshot",
              relativePom,
              null,
              null,
              null,
              null,
              null));
      return Optional.empty();
    }
    String text;
    try {
      long size = Files.size(pom);
      if (size > ExtractionLimits.MAX_TEXT_FILE_BYTES) {
        Map<String, Object> details = new TreeMap<>();
        details.put("bytes", size);
        details.put("maxBytes", ExtractionLimits.MAX_TEXT_FILE_BYTES);
        collector.addDiagnostic(
            new DiagnosticFact(
                "POM_TOO_LARGE",
                "warning",
                "pom.xml acima do limite de tamanho; ignorado",
                relativePom,
                null,
                null,
                null,
                null,
                details));
        return Optional.empty();
      }
      text = Files.readString(pom, StandardCharsets.UTF_8);
    } catch (Exception e) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "POM_INVALID",
              "warning",
              "Não foi possível ler pom.xml: " + e.getClass().getSimpleName(),
              relativePom,
              null,
              null,
              null,
              null,
              null));
      return Optional.empty();
    }
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
      factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
      factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
      factory.setXIncludeAware(false);
      factory.setExpandEntityReferences(false);
      factory.setNamespaceAware(false);
      DocumentBuilder builder = factory.newDocumentBuilder();
      builder.setErrorHandler(
          new ErrorHandler() {
            @Override
            public void warning(SAXParseException exception) {}

            @Override
            public void error(SAXParseException exception) throws SAXException {
              throw exception;
            }

            @Override
            public void fatalError(SAXParseException exception) throws SAXException {
              throw exception;
            }
          });
      Document doc = builder.parse(new InputSource(new StringReader(text)));
      Element project = doc.getDocumentElement();
      String artifactId = directChildText(project, "artifactId");
      if (artifactId == null || artifactId.isBlank()) {
        collector.addDiagnostic(
            new DiagnosticFact(
                "POM_INVALID",
                "warning",
                "pom.xml sem artifactId no projeto",
                relativePom,
                null,
                null,
                null,
                null,
                null));
        return Optional.empty();
      }
      artifactId = artifactId.trim();
      String groupId = directChildText(project, "groupId");
      if (groupId == null || groupId.isBlank()) {
        Element parent = directChildElement(project, "parent");
        groupId = parent == null ? null : directChildText(parent, "groupId");
      }
      groupId = groupId == null || groupId.isBlank() ? null : groupId.trim();
      String packaging = directChildText(project, "packaging");
      boolean packagingPom =
          "pom".equalsIgnoreCase(packaging == null ? "" : packaging)
              || directChildElement(project, "modules") != null;

      String key = KeyFactory.moduleKey(groupId, artifactId);
      Map<String, Object> metadata = new TreeMap<>();
      metadata.put("artifactId", artifactId);
      if (groupId != null) metadata.put("groupId", groupId);
      metadata.put("buildTool", "maven");
      metadata.put("derivationSource", "maven");

      Evidence evidence =
          Span.atText(
              relativePom, text, "<artifactId>" + artifactId + "</artifactId>", "manifest");
      NodeFact node =
          new NodeFact(
              key,
              "module",
              artifactId,
              groupId == null ? artifactId : groupId + ":" + artifactId,
              null,
              null,
              null,
              "direct",
              null,
              metadata,
              List.of(evidence));
      collector.addNode(node);
      return Optional.of(new ParsedPom(key, node, packagingPom));
    } catch (SAXParseException e) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "POM_INVALID",
              "warning",
              "pom.xml inválido: XML malformado ou com DTD/entidade externa",
              relativePom,
              positiveOrNull(e.getLineNumber()),
              positiveOrNull(e.getColumnNumber()),
              null,
              null,
              null));
      return Optional.empty();
    } catch (Exception e) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "POM_INVALID",
              "warning",
              "pom.xml inválido: " + e.getClass().getSimpleName(),
              relativePom,
              null,
              null,
              null,
              null,
              null));
      return Optional.empty();
    }
  }

  private static Integer positiveOrNull(int value) {
    return value > 0 ? value : null;
  }

  private static String directChildText(Element parent, String tag) {
    Element child = directChildElement(parent, tag);
    if (child == null) return null;
    String text = child.getTextContent();
    return text == null ? null : text.trim();
  }

  private static Element directChildElement(Element parent, String tag) {
    NodeList children = parent.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
      Node n = children.item(i);
      if (n.getNodeType() == Node.ELEMENT_NODE && tag.equals(n.getNodeName())) {
        return (Element) n;
      }
    }
    return null;
  }
}
