set -eu

spawn=$(java -cp /bootstrap/plugins/Hycopy.jar io.github.mebsic.core.tool.LimboSpawnResolverCli)
IFS=' ' read -r x y z yaw pitch <<EOF
${spawn}
EOF

world=/tmp/hycopy-limbo-world
rm -rf "${world}"
mkdir -p "${world}/DIM1"
cp "${1}/level.dat" "${world}/"
cp -R "${1}/DIM1/region" "${world}/DIM1/"

exec java -Xms16m -Xmx128m -jar /app/HycopyLimbo.jar "${world}" "${x}" "${y}" "${z}" "${yaw}" "${pitch}"
