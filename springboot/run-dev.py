from pathlib import Path
import os
import sys

from dotenv import dotenv_values


springboot = Path(__file__).resolve().parent
environment = os.environ.copy()
local = dotenv_values(springboot.parent / ".env")
for key in (
    "VISION_CATALOG_JDBC_URL", "VISION_CATALOG_USERNAME", "VISION_CATALOG_PASSWORD",
    "GPT_API_KEY", "OPENAI_API_KEY", "VISION_OPENAI_MODEL", "VISION_OPENAI_REASONING_EFFORT",
    "VISION_DECISION_PROVIDER", "VISION_OPENAI_DECISION_MODEL", "VISION_DECISION_TIMEOUT",
):
    if local.get(key):
        environment.setdefault(key, local[key])
if environment.get("GPT_API_KEY") or environment.get("OPENAI_API_KEY"):
    environment.setdefault("VISION_CHAT_PROVIDER", "openai")

os.chdir(springboot)
if sys.argv[1:2] == ["--docker"]:
    if environment.get("GPT_API_KEY") or environment.get("OPENAI_API_KEY"):
        environment.setdefault("VISION_DECISION_PROVIDER", "openai")
    preview = dotenv_values(springboot / ".data/docker-preview.env")
    for key in ("SERVER_SERVLET_CONTEXT_PATH", "VISION_DIAGNOSTICS_VIEW_TOKEN", "VISION_HTTP_PORT", "VISION_DOCKER_DATA_DIR"):
        if preview.get(key):
            environment.setdefault(key, preview[key])
    data = Path(environment.get("VISION_DOCKER_DATA_DIR", ".data/docker")).resolve()
    data.mkdir(mode=0o700, parents=True, exist_ok=True)
    environment["VISION_DOCKER_DATA_DIR"] = str(data)
    environment.setdefault("VISION_DOCKER_UID", str(os.getuid()))
    environment.setdefault("VISION_DOCKER_GID", str(os.getgid()))
    os.execvpe("docker", ["docker", "compose", *sys.argv[2:]], environment)

java = str(Path(environment["JAVA_HOME"]) / "bin/java") if environment.get("JAVA_HOME") else "java"
jar = environment.get("VISION_DEV_JAR", "build/libs/vision-0.0.1.jar")
os.execvpe(java, [java, "-jar", jar, "--server.address=127.0.0.1", *sys.argv[1:]], environment)
