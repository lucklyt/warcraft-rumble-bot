from distutils.core import setup

from Cython.Build import cythonize

targets = ["conf/conf.py", "process_control/main_process.py", "adaptor/android_adaptor.py",
           "utils/script_helper.py", "process_control/battle_processor.py", "detect/energy.py",
           "model/units.py", "detect/image_cv.py", "process_control/game_processor.py", 
           "process_control/context.py", "process_control/statistics_manager.py",
           "action/game_actions.py", "detect/game_state.py"]

setup(name='warcraft_rumble',
      ext_modules=cythonize(targets))
