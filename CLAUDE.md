# lettuce-plugins

See README.md for layout, building and releasing.

Standard for every new or changed command: add it to help and give it full tab completion in the same change.
Details are under "Command standard" in README.md.

Merging: when the owner asks for a feature or fix, build it on a branch, open a PR and merge it into `main` once the PR
build passes, without waiting to be asked. Don't merge a failing build. Afterwards, check that the `main` build
published the release and report the jar name.
