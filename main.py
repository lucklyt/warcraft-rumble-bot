# cython: language_level=3
import sys
import traceback
from multiprocessing import freeze_support

from conf.conf import log
from process_control import main_process

if __name__ == "__main__":
    freeze_support()
    try:
        log.info("start app from script!")
        main_process.run()
    except KeyboardInterrupt:
        sys.exit()
    except Exception as e:
        log.error(traceback.format_exc())
