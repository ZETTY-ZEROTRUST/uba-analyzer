# C4 architecture diagrams

These PlantUML C4 diagrams use the existing ZETTY palette: navy for people, blue for the system in scope, and gray for external systems or planned components. Dashed lines mark planned integrations. A blue UBA Worker container does **not** imply that every behavior inside it exists; see the implementation status in the repository [README](../../README.md).

## C1: System context

![ZETTY UBA system context](c1-system-context.png)

[PlantUML source](c1-system-context.puml) · [SVG](c1-system-context.svg)

## C2: Containers

![ZETTY UBA containers](c2-containers.png)

[PlantUML source](c2-containers.puml) · [SVG](c2-containers.svg)

## C3: Worker components

![ZETTY UBA worker components](c3-worker-components.png)

[PlantUML source](c3-worker-components.puml) · [SVG](c3-worker-components.svg)

The Backend produces JSON security logs. Alloy reads the file and sends the security stream to Loki. The Worker reads Loki; it has no direct access to Backend business PostgreSQL or Redis. The cloud provider and Backend verdict-delivery contract remain undecided.

The [UBA ERD](uba.puml) describes data relationships and is not a C4 level. Rendered PNG and SVG files are included so the diagrams can be reviewed without a local PlantUML installation.

References: [PlantUML C4 standard library](https://plantuml.com/en/stdlib), [C4-PlantUML](https://github.com/plantuml-stdlib/C4-PlantUML), [C4 model](https://c4model.com/).
