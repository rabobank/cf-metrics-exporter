## Release process

This repository uses a GitHub Actions workflow to build and publish releases.
It does not perform any commits or tag moves on your behalf.
The release tag is the only source of the release version.

Workflows:
- Prepare Release (pre-tag): `.github/workflows/prepare-release.yml` (optional helper; do not rely on CI to push commits)
- Release (publish + deploy): `.github/workflows/release.yml`

Versioning rules
- Tags must NOT start with a leading "v". Use plain semantic versions like `1.2.3`.
- `pom.xml` uses `<version>${revision}</version>`. The release workflow passes `-Drevision=<tag>`.
- All other builds use the default `LOCAL-SNAPSHOT`. There is no version to bump before or after a release.
- To build a tag yourself with its release version, run `./mvnw clean package -Drevision=1.2.3`.

Standard flow
1) Prepare the release (pre-tag)
    - Ensure `CHANGELOG.md` on main has a section for the version, for example `### 1.2.3: January 2027`.
    - Create and push an annotated Git tag for the version (example: `1.2.3`).
    - Optionally, create a draft GitHub Release for that tag with the desired notes.

2) Publish the GitHub Release
    - Publishing triggers the "Release" workflow (on: release: published).

3) Publish and deploy (performed by CI)
    - CI checks out the tag and verifies the tag format and the `CHANGELOG.md` section.
    - If a check fails, the workflow fails and prints the reason. No commits or tag moves are performed by CI.
    - If the checks pass, CI builds and deploys artifacts to Maven Central with the release profile and attaches the built JAR to the GitHub Release.

Notes
- CI will not create commits, move tags, or push to branches.
