set -eu

spawn=$(java -cp /bootstrap/plugins/Hycopy.jar io.github.mebsic.core.tool.LimboSpawnResolverCli)
IFS=' ' read -r x y z yaw pitch <<EOF
${spawn}
EOF

world=/tmp/hycopy-limbo-world
rm -rf "${world}"
mkdir -p "${world}"
cp -R "${1}/." "${world}/"

exec java -Xms16m -Xmx128m -jar /app/HycopyLimbo.jar "${world}" "${x}" "${y}" "${z}" "${yaw}" "${pitch}"
