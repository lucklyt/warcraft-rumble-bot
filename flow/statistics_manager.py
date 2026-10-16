# cython: language_level=3
import datetime as dt
import time

from conf.conf import log


class StatisticsManager:
    def __init__(self):
        self.victory = 0
        self.failed = 0
        self.draw = 0
        self.total = 0
        self.got_exp = 0
        self.start_time = time.time()
        self.continues_failed = 0
        self.continues_victory = 0
        self.exp_0_cnt = 0
        self.last_battle_result = ""
        self.unit_got_exp = dict()

    def reset(self):
        self.victory = 0
        self.failed = 0
        self.draw = 0
        self.total = 0
        self.got_exp = 0
        self.start_time = time.time()
        self.continues_failed = 0
        self.continues_victory = 0
        self.last_battle_result = ""
        self.unit_got_exp = dict()
        self.exp_0_cnt = 0

    def add_victory(self):
        self.victory += 1
        self.total += 1
        self.last_battle_result = "victory"
        self.continues_failed = 0
        self.continues_victory += 1

    def add_failed(self):
        self.failed += 1
        self.total += 1
        self.last_battle_result = "failed"
        self.continues_failed += 1
        self.continues_victory = 0

    def add_draw(self):
        self.draw += 1
        self.total += 1
        self.last_battle_result = "draw"
        self.continues_failed += 1
        self.continues_victory = 0

    def add_unknown(self):
        self.victory += 1 # 暂时保留原有逻辑，未知也算胜利？或者只是为了不中断流程
        self.total += 1
        self.last_battle_result = "unknown"
        self.continues_victory = 0

    def add_exp(self, exp, unit_name=None):
        if exp == 0:
            self.exp_0_cnt += 1
        else:
            self.exp_0_cnt = 0
        self.got_exp += exp
        
        if unit_name:
            self.unit_got_exp[unit_name] = self.unit_got_exp.get(unit_name, 0) + exp

    def get_run_time(self):
        return time.time() - self.start_time

    def get_exp_rate(self):
        run_time = self.get_run_time()
        if run_time > 0:
            return self.got_exp / run_time
        return 0

    def log_battle_result(self, exp):
        # 模拟原有的日志输出逻辑
        # 扣除休息时间估算：int((total - 1) / 40) * 1800  (原逻辑)
        # 这里为了简化，暂时直接使用当前时间差，后续可以优化休息时间的记录
        
        # 原逻辑中的休息时间扣除比较硬编码，建议后续在 ProcessControl 中精确记录休息时间
        # 这里暂时保持原样，但需要注意 total 引用
        
        # 重新实现原有的复杂日志格式
        # detail_info = "结算，已运行时间 %s, 总场次 %d,总获取经验值 %d(+%d), 胜利 %d(连胜%d), 失败 %d, 平局 %d, 胜率 %.2f, 单局平均时长 %d秒"
        
        run_time_seconds = time.time() - self.start_time - int((self.total - 1) / 40) * 1800
        if self.total > 0:
            avg_time = run_time_seconds / self.total
            win_rate = self.victory / self.total
        else:
            avg_time = 0
            win_rate = 0

        detail_info = "结算，已运行时间 %s, 总场次 %d,总获取经验值 %d(+%d), 胜利 %d(连胜%d), 失败 %d, 平局 %d, 胜率 %.2f, 单局平均时长 %d秒" % (
            dt.timedelta(seconds=run_time_seconds), 
            self.total, 
            self.got_exp, 
            exp, 
            self.victory,
            self.continues_victory,
            self.failed, 
            self.draw, 
            win_rate, 
            avg_time
        )
        log.info(detail_info)
