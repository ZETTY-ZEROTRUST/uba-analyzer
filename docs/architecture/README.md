# C4 target architecture

These diagrams describe the approved target. Only application bootstrap and a partial range-query extractor currently exist. Blue denotes owned elements, dark blue people, and gray external elements; colors do not indicate implementation completeness.

- [C1 system context](c1-system-context.png) / [PlantUML](c1-system-context.puml)
- [C2 containers](c2-containers.png) / [PlantUML](c2-containers.puml)
- [C3 worker components](c3-worker-components.png) / [PlantUML](c3-worker-components.puml)
- [Four-table ERD source](uba.puml)

Render with PlantUML including its bundled C4 library. PNG and SVG outputs are checked in. Run `java -jar /path/to/plantuml.jar -tpng docs/architecture/c*.puml` and repeat with `-tsvg`.

The Worker emits findings directly to its own log. Alloy collects that file; Grafana queries Loki. There is no Backend verdict callback or Grafana PostgreSQL datasource in this target. Commit-to-log publication is not guaranteed across process failure. The database ERD is unchanged by this package reorganization.
