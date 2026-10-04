#!/usr/bin/env bash
# Prints the CI build matrix as JSON: one {"mc", "loader"} entry for every loader a versions/<mc>.properties
# file names. Fabric needs fabric.api, NeoForge needs neoforge, Forge needs forge.
set -euo pipefail
cd "$(dirname "$0")/../.."

entries=()
for file in versions/*.properties; do
    mc=$(basename "$file" .properties)
    for loader in fabric neoforge forge; do
        key=$loader
        [ "$loader" = fabric ] && key=fabric.api
        if grep -q "^${key//./\\.}=" "$file"; then
            entries+=("{\"mc\":\"$mc\",\"loader\":\"$loader\"}")
        fi
    done
done

(IFS=,; echo "[${entries[*]}]")
