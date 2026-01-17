from distutils.core import setup

from Cython.Build import cythonize

targets = ["conf/conf.py", "process_control/main_process.py", "emulator/adb_helper.py",
           "emulator/script_helper.py", "process_control/battle_processor.py", "emulator/energy.py",
           "emulator/units.py", "detect/image_cv.py", "process_control/game_processor.py", "process_control/context.py", "process_control/statistics_manager.py"]

setup(name='warcraft_rumble',
      ext_modules=cythonize(targets))
