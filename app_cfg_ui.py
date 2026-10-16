import multiprocessing

multiprocessing.freeze_support()
import traceback

from nicegui import app, ui
import threading
import time

from local_file_picker import LocalFilePicker

from conf import conf
from conf.conf import log
import logging

# 程序是否在运行
is_running = False


def run_game():
    global is_running
    try:
        import main
        run_button.enable()
        while (not conf.schedule_check()) and is_running:
            run_button.text = str(conf.schedule_countdown()) + " 后开始"
            time.sleep(1)
        if not is_running:
            return
        run_button.text = '停止'
        from flow import main_process
        main_process.run()
    except Exception as e:
        log.error("run game error:  " + traceback.format_exc())
    finally:
        is_running = False
        run_button.enable()
        run_button.text = '启动'


def stop_game():
    global is_running
    run_button.text = "停止中..."
    from flow import main_process
    main_process.stop()
    is_running = False


def start_game():
    global is_running
    run_button.text = "启动中..."
    is_running = True
    threading.Thread(target=run_game).start()


def handle_shutdown():
    if is_running:
        stop_game()
    log.warning('程序已退出')


ui.add_head_html('''
    <style>
        .nicegui-content {
            padding: 0;
        }
    </style>
''')

with ui.card().tight().classes('w-full h-screen no-shadow p-0') as card:
    with ui.tabs().classes('w-full h-20') as base_tabs:
        ui.tab('cfg', label='配置与运行', icon='settings').classes('w-1/2')
        ui.tab('log', label='日志', icon='article').classes('w-1/2')
    with ui.tab_panels(base_tabs, value='cfg').classes('w-full h-5/6 mb-auto bg-transparent'):
        # 配置
        with ui.tab_panel('cfg').classes('w-full h-full p-4 overflow-y-auto'):
            with ui.row():
                ui.label("调试").style('color: #6E93D6; font-size: 150%; font-weight: 300')
            ui.label('日志级别')
            ui.radio(["DEBUG", "INFO"], value=conf.get_log_level(),
                     on_change=lambda e: conf.set_log_level(e.value)).props('inline')
            ui.separator()

            with ui.row():
                ui.label("模拟器").style('color: #6E93D6; font-size: 150%; font-weight: 300')
            with ui.row().classes('w-full'):
                ui.number(label='模拟器端口号', value=conf.adb_port(), min=0, precision=0,
                          format='%.0f',
                          on_change=lambda e: conf.set_adb_port(int(e.value)))
                with ui.icon('help_outline'):
                    ui.tooltip('模拟器的adb端口，在模拟器设置中能看到，雷电模拟器是5555').classes(
                        'bg-sky-900')
            ui.separator()
            with ui.row().classes('w-full'):
                emulator_path = ui.input(label='模拟器exe路径', value=conf.get_emulator_path(),
                                         on_change=lambda e: conf.set_emulator_path(e.value))
                with ui.icon('help_outline'):
                    ui.tooltip('配置模拟器路径后异常退出会自动重启').classes(
                        'bg-sky-900')

                async def pick_file() -> None:
                    result = await LocalFilePicker('~', multiple=True)
                    emulator_path.value = result[0]

                ui.button(on_click=pick_file, icon='folder')
            ui.separator()

            with ui.row():
                ui.label("游戏").style('color: #6E93D6; font-size: 150%; font-weight: 300')
            with ui.row().classes('w-full'):
                ui.label('游戏模式')
                with ui.icon('help_outline'):
                    ui.tooltip('自动先做任务，做完后打竞技场').classes(
                        'bg-sky-900')
            ui.radio({'pve': '任务', 'pvp': '竞技', 'halloween': '万圣节', 'winter': '冬幕节', 'arthas': '阿尔萨斯', '': '自动'}, value=conf.game_mode(),
                     on_change=lambda e: conf.set_game_mode(e.value)).props('inline')
            ui.separator()

            with ui.row().classes('w-full'):
                ui.label('定时运行')
                with ui.icon('help_outline'):
                    ui.tooltip(
                        '在配置时间范围内运行游戏，在配置时间范围外关闭游戏，需要点击运行并保持脚本开启').classes(
                        'bg-sky-900')
            with ui.dialog() as start_dialog, ui.card():
                ui.label('选择开始时间')
                ui.time(value='08:00', on_change=lambda e: schedule_start_time_event(e.value))
                ui.button('确认', on_click=start_dialog.close)
            with ui.dialog() as end_dialog, ui.card():
                ui.label('选择结束时间')
                ui.time(value='00:00', on_change=lambda e: schedule_end_time_event(e.value))
                ui.button('确认', on_click=end_dialog.close)

            def schedule_switch_event(value):
                conf.set_schedule_switch(value)
                start_time.set_visibility(value)
                end_time.set_visibility(value)
                sep.set_visibility(value)

            def schedule_start_time_event(value):
                conf.set_schedule_start_time(value)
                start_time.set_text(value)
                start_time.update()

            def schedule_end_time_event(value):
                conf.set_schedule_end_time(value)
                end_time.set_text(value)
                start_time.update()

            with ui.row().classes('w-full'):
                ui.switch('', value=conf.get_schedule_switch(),
                          on_change=lambda e: schedule_switch_event(e.value))
                start_time = ui.button(conf.get_schedule_start_time(), on_click=start_dialog.open)
                sep = ui.label('至').style('margin-top:5px')
                end_time = ui.button(conf.get_schedule_end_time(), on_click=end_dialog.open)
                schedule_switch_event(conf.get_schedule_switch())
            ui.separator()

        # 日志
        with ui.tab_panel('log').classes('w-full h-full bg-transparent'):

            class LogElementHandler(logging.Handler):
                """A log handler that emits messages to a log element."""

                def __init__(self, element: ui.log, level: int = logging.NOTSET) -> None:
                    self.element = element
                    super().__init__(level)
                    self.formatter = logging.Formatter('[%(asctime)s] %(message)s')

                def emit(self, record: logging.LogRecord) -> None:
                    try:
                        msg = self.format(record)
                        if hasattr(self.element, 'client') and self.element.client and not self.element.client.has_socket_connection:
                            return
                        self.element.push(msg)
                    except (AttributeError, RuntimeError):
                        pass
                    except Exception:
                        self.handleError(record)

            log_ui = ui.log(max_lines=10000).classes('w-full h-full').style("color: #6E93D6;")
            log.addHandler(LogElementHandler(log_ui))

    # 启动/停止
    def control_app() -> None:
        run_button.disable()
        if is_running:
            stop_game()
        else:
            start_game()

    run_button = ui.button('启动', on_click=control_app).classes("w-full h-10")

dark = ui.dark_mode()
dark.auto()
app.on_shutdown(handle_shutdown)
app.native.window_args['resizable'] = True
app.native.window_args['title'] = '魔兽自作战'
app.native.start_args['debug'] = False
ui.run(native=True, window_size=(500, 600), reload=False, title="魔兽自作战")
