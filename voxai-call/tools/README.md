# P0 媒体回声验证

仅用于本地独占测试通道。两个终端设置相同的随机 PROBE_TOKEN 和 PROBE_MEDIA_BASE=ws://127.0.0.1:8087。确保端口空闲，独立编排器未启动。

1. 在 IntelliCall-Pro/services/orchestrator 运行 `PYTHONPATH=src uv run --no-project --with-requirements requirements-probe.txt python -m intellicall.media_probe`。
2. 确认本机 FreeSWITCH 已加载 mod_earshot，使用没有媒体任务的测试通道，在平台根目录运行 `python3 voxai-call/tools/media_probe.py <客户腿UUID>`。
3. 使用耳机说话，确认回声完整，10 秒后停止。命令成功仅代表控制请求成功，需实际听音。测试期间关闭 VAD，避免自身语音打断回声。
