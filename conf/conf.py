# cython: language_level=3
import logging
import os
import shutil
import sys
import time
from datetime import datetime, timedelta
from logging import handlers

import yaml
from adb_shell.auth.keygen import keygen

# 加载 .env 文件中的环境变量（如果安装了 python-dotenv）
try:
    from dotenv import load_dotenv
except ImportError:
    load_dotenv = None

if load_dotenv:
    load_dotenv()

if getattr(sys, 'frozen', False):
    application_path = getattr(sys, '_MEIPASS', os.path.dirname(sys.executable))
    if sys.platform == 'darwin':
        user_data_path = os.path.expanduser('~/Library/Application Support/WarcraftRumbleBot')
    else:
        user_data_path = os.path.dirname(sys.executable)
else:
    application_path = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    user_data_path = application_path
user_data_path = os.environ.get('RUMBLE_DATA_DIR', user_data_path)
conf_dir = os.path.join(user_data_path, "conf")
os.makedirs(conf_dir, exist_ok=True)
conf_path = os.path.join(conf_dir, "app.yaml")
if not os.path.exists(conf_path):
    shutil.copyfile(os.path.join(application_path, "conf", "app.yaml"), conf_path)
static_path = os.path.join(application_path, "static")
log_dir = os.path.join(user_data_path, "log")
if not os.path.exists(log_dir):
    os.makedirs(log_dir)
cache_dir = os.path.join(user_data_path, "cache")
if not os.path.exists(cache_dir):
    os.mkdir(cache_dir)

ocr_path = os.path.join(static_path, "ocr")
public_key = os.path.join(conf_dir, "rsa.pub")
private_key = os.path.join(conf_dir, "rsa")
log = logging.getLogger("warcraft-rumble")
handler = handlers.TimedRotatingFileHandler(
    os.path.join(log_dir, str(int(time.time())) + "_" + str(os.getpid()) + ".log"),
    encoding="utf-8",
    when="H")
formatter = logging.Formatter('%(asctime)s %(levelname)-8s %(message)s')
handler.setFormatter(formatter)
log.addHandler(handler)
if not os.path.exists(private_key) or not os.path.exists(public_key):
    keygen(private_key)
try:
    data = yaml.load(open(conf_path, encoding="utf-8"), Loader=yaml.FullLoader)
except Exception as e:
    log.error("解析配置文件失败，请检查配置格式是否正确，错误信息：%s", e)
    input("按回车退出")
    sys.exit(0)
pve_data = data.get("pve", {})


def adb_port():
    return data.get("adb", {}).get("port", 0)


def game_mode():
    return data.get("game_mode", "")


def set_game_mode(mode):
    data["game_mode"] = mode
    save_file()
    log.debug("set game mode %s", mode)




def get_slide_duration():
    return data.get("emulator", {}).get("slide_duration", [500, 1000])


def get_pos_deviation():
    return data.get("emulator", {}).get("pos_deviation", 10)

def get_log_level():
    return data.get("log", {}).get("level", "INFO")


def set_log_level(level):
    data["log"]["level"] = level
    save_file()
    log.debug("set log level %s", level)
    log.setLevel(logging.getLevelName(level))




def get_cv_threshold():
    return data.get("model", {}).get("cv_threshold", 0.8)


def get_touch_delay():
    return data.get("emulator", {}).get("touch_delay", 40)


def get_emulator_path():
    return data.get("emulator", {}).get("path", "")


def set_emulator_path(emulator_path):
    data["emulator"]["path"] = emulator_path
    save_file()
    log.debug("set emulator_path %s", emulator_path)


def get_capture_file_name():
    return data.get("log").get("capture_file_name", "screen")


def get_app_package():
    return data.get("adb", {}).get("app_package", "")


def get_app_activity():
    return data.get("adb", {}).get("app_activity", "")


def set_adb_port(port):
    data["adb"]["port"] = port
    save_file()
    log.debug("set port %s", port)




def set_schedule_switch(value: bool):
    if not data.get("scheduled"):
        data["scheduled"] = dict()
    data["scheduled"]["enabled"] = value
    save_file()


def get_schedule_switch():
    return data.get("scheduled", {}).get("enabled", False)


def set_schedule_start_time(value):
    if not data.get("scheduled"):
        data["scheduled"] = dict()
    data["scheduled"]["start_time"] = value
    save_file()


def get_schedule_start_time():
    return data.get("scheduled", {}).get("start_time", None)


def set_schedule_end_time(value):
    if not data.get("scheduled"):
        data["scheduled"] = dict()
    data["scheduled"]["end_time"] = value
    save_file()


def get_schedule_end_time():
    return data.get("scheduled", {}).get("end_time", None)


def save_file():
    with open(conf_path, "w", encoding="utf-8") as f:
        yaml.dump(data, f, encoding="utf-8", allow_unicode=True, sort_keys=False)


def judge_time_range(st, et):
    now = datetime.now().strftime("%H:%M")
    if st > et:
        return st <= now <= "24:00" or "00:00" <= now <= et
    return st <= now <= et


def schedule_check():
    if not get_schedule_switch():
        return True
    if judge_time_range(get_schedule_start_time(), get_schedule_end_time()):
        return True
    return False


def schedule_countdown():
    now = datetime.now()
    start_time = datetime.strptime(str(now.date()) + get_schedule_start_time(), "%Y-%m-%d%H:%M")
    if now < start_time:
        delta = start_time - now
    else:
        delta = start_time + timedelta(days=1) - now
    return timedelta(seconds=int(delta.total_seconds()))


log.setLevel(logging.getLevelName(get_log_level()))
