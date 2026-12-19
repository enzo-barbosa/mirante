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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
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

/** Lê o pom.xml (XML sem DTD/XXE) e emite o nó de módulo Maven. */
public final class ModuleReader {

  private ModuleReader() {}

  public static Optional<NodeFact> read(Path root, FactCollector collector) {
    Path pom = root.resolve("pom.xml");
    if (Files.isSymbolicLink(pom)) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "FILE_SYMLINK_IGNORED",
              "warning",
              "pom.xml é symlink; ignorado",
              "pom.xml",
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
              "pom.xml não encontrado na raiz do snapshot",
              "pom.xml",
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
                "pom.xml",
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
              "pom.xml",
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
                "pom.xml",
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

      String key = KeyFactory.moduleKey(groupId, artifactId);
      Map<String, Object> metadata = new TreeMap<>();
      metadata.put("artifactId", artifactId);
      if (groupId != null) metadata.put("groupId", groupId);
      metadata.put("buildTool", "maven");
      metadata.put("derivationSource", "maven");

      Evidence evidence =
          Span.atText("pom.xml", text, "<artifactId>" + artifactId + "</artifactId>", "manifest");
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
      return Optional.of(node);
    } catch (SAXParseException e) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "POM_INVALID",
              "warning",
              "pom.xml inválido: XML malformado ou com DTD/entidade externa",
              "pom.xml",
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
              "pom.xml",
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
