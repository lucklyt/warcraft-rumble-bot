from distutils.core import setup

from Cython.Build import cythonize

targets = ["conf/conf.py", "flow/main_process.py", "adaptor/android_adaptor.py",
           "utils/cv_utils.py", "flow/battle_processor.py", "detect/energy.py",
           "model/units.py", "detect/image_cv.py", "flow/game_processor.py",
           "flow/context.py", "flow/statistics_manager.py",
           "action/game_actions.py", "detect/game_state.py"]

setup(name='warcraft_rumble',
      ext_modules=cythonize(targets))
