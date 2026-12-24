from ai_match import ai_match
from threading import Lock
from utility import *
import prettytable
import time

AIPath = "C:/Users/sunyu/gomoku/PentaZen-Cpp/test/exe/pbrain-"

# AI list, with AI name, timeout_turn, target/benchmark info
p = 2
AIs = [
    ["PentaZen", 100 * p, "t"],
    ["AlphaGomoku64", 200 * p, "b"],
    ["deepfire-x64", 200 * p, "b"],
    ["embryo20_s", 200 * p, "b"],
    ["Hewer18.S", 200 * p, "b"],
    ["SlowRenju_x64", 200 * p, "b"],
    ["Tito2014", 200 * p, "b"],
    ["whose20190401x64", 200 * p, "b"],
    ["XoXo.S", 200 * p, "b"],
    ["Yixin2018", 200 * p, "b"],
]

BoardSize = 15
MaxWorkers = 14
Rule = 1

StatDict = dict()
ScoreDict = dict()

Mutex = Lock()


# Setting of one game
class Setting:
    def __init__(self, opening, opening_num, cmd_1, cmd_2, timeout_turn_1, timeout_turn_2):
        self.opening = opening
        self.opening_num = opening_num
        self.cmd_1 = cmd_1
        self.cmd_2 = cmd_2
        self.timeout_turn_1 = timeout_turn_1
        self.timeout_turn_2 = timeout_turn_2

    def show_info(self):
        print "opening", self.opening_num, self.opening
        print self.cmd_1, self.timeout_turn_1, "vs", self.cmd_2, self.timeout_turn_2


# Run one game
def run_game(setting):
    ai_1 = setting.cmd_1
    ai_2 = setting.cmd_2

    game = ai_match(board_size=BoardSize,
                    opening=str_to_pos(setting.opening),
                    cmd_1=AIPath + ai_1 + ".exe",
                    cmd_2=AIPath + ai_2 + ".exe",
                    protocol_1="new",
                    protocol_2="new",
                    timeout_turn_1=setting.timeout_turn_1,
                    timeout_turn_2=setting.timeout_turn_2,
                    timeout_match_1=86400000,
                    timeout_match_2=86400000,
                    max_memory_1=350 * 1024 * 1024,
                    max_memory_2=350 * 1024 * 1024,
                    game_type=1,
                    rule=Rule,
                    folder_1="C:/Users/sunyu/gomoku/piskvork/output/",
                    folder_2="C:/Users/sunyu/gomoku/piskvork/output/",
                    working_dir_1="C:/Users/sunyu/gomoku/piskvork/exe/",
                    working_dir_2="C:/Users/sunyu/gomoku/piskvork/exe/",
                    tolerance=1000)

    msg, psq, result, endby = game.play()

    result_info = ""
    endby_info = ""

    if endby == 0:
        endby_info = "draw/five"
    elif endby == 1:
        endby_info = "foul"
    elif endby == 2:
        endby_info = "timeout"
    elif endby == 3:
        endby_info = "illegal coordinate"
    elif endby == 4:
        endby_info = "crash"

    with Mutex:
        if result == 0:
            result_info = "draw"
            StatDict[ai_1]["win"] += 0.5
            StatDict[ai_1]["lose"] += 0.5
            StatDict[ai_2]["win"] += 0.5
            StatDict[ai_2]["lose"] += 0.5
            ScoreDict[ai_2][ai_1] += 0.5
            ScoreDict[ai_1][ai_2] += 0.5
        elif result == 1:
            result_info = ai_2 + " wins"
            StatDict[ai_2]["win"] += 1.0
            StatDict[ai_1]["lose"] += 1.0
            ScoreDict[ai_2][ai_1] += 1.0
        elif result == 2:
            result_info = ai_1 + " wins"
            StatDict[ai_1]["win"] += 1.0
            StatDict[ai_2]["lose"] += 1.0
            ScoreDict[ai_1][ai_2] += 1.0

        print "================================================================================"
        setting.show_info()
        # print msg
        print "result", result_info, "endby", endby_info


# Output match result table
def print_result():
    # Sort AIs by winning games in descending order
    sorted_ais = []
    win_dict = dict()

    for i in StatDict.items():
        win_dict[i[0]] = i[1]["win"]

    for i in sorted(win_dict.items(), key=lambda kv: (kv[1], kv[0]), reverse=True):
        sorted_ais.append(i[0])

    # Construct table fields
    x = prettytable.PrettyTable(align="c", hrules=prettytable.ALL, padding_width=1)
    first_row = ["", "WIN", "LOSE"]

    for ai in sorted_ais:
        name = ai[0:3] + "." + ai[-3:]
        first_row.append(name.upper())
    x.field_names = first_row

    # fill in scores
    for ai_1 in sorted_ais:
        row = [ai_1.upper(), StatDict[ai_1]["win"], StatDict[ai_1]["lose"]]
        for ai_2 in sorted_ais:
            if ai_1 == ai_2:
                score = "-"
            else:
                score = str(ScoreDict[ai_1][ai_2]) + ":" + str(ScoreDict[ai_2][ai_1])
            row.append(score)
        x.add_row(row)

    print "================================================================================"
    print x


if __name__ == '__main__':
    openings = read_opening("C:/Users/sunyu/gomoku/PentaZen-Cpp/test/openings.txt", BoardSize)
    settings = []
    opening_num = 0

    startTime = time.asctime(time.localtime(time.time()))
    print "start", startTime

    for ai in AIs:
        print ai

    # Initialize stat and score dictionaries
    for ai in AIs:
        dict_2d_update(StatDict, ai[0], "win", 0.0)
        dict_2d_update(StatDict, ai[0], "lose", 0.0)
    for ai_1 in AIs:
        for ai_2 in AIs:
            dict_2d_update(ScoreDict, ai_1[0], ai_2[0], 0.0)
            dict_2d_update(ScoreDict, ai_2[0], ai_1[0], 0.0)

    # Generate all games
    for opening in openings:
        for ai_1 in AIs:
            for ai_2 in AIs:
                if ai_1[2] == "t" and ai_2[2] == "b":
                    settings.append(Setting(opening, opening_num, ai_1[0], ai_2[0], ai_1[1], ai_2[1]))
                    settings.append(Setting(opening, opening_num, ai_2[0], ai_1[0], ai_2[1], ai_1[1]))
        opening_num = opening_num + 1

    # Run games in parallel
    with BoundThreadPoolExecutor(max_workers=MaxWorkers) as executor:
        for setting in settings:
            executor.submit(run_game, setting)

    print_result()

    endTime = time.asctime(time.localtime(time.time()))
    print "end", endTime
'''
if __name__ == '__main__':
    # Restore and print result table
    for ai in AIs:
        dict_2d_update(StatDict, ai[0], "win", 0.0)
        dict_2d_update(StatDict, ai[0], "lose", 0.0)
    for ai_1 in AIs:
        for ai_2 in AIs:
            dict_2d_update(ScoreDict, ai_1[0], ai_2[0], 0.0)
            dict_2d_update(ScoreDict, ai_2[0], ai_1[0], 0.0)

    with open("0.out", "r") as f:
        while True:
            line = f.readline()
            if len(line) <= 0:
                break
            if "vs" in line:
                arr = str.split(line)
                ai_1 = arr[0]
                ai_2 = arr[3]
                line = f.readline()
                arr = str.split(line)
                if arr[2] == "wins":
                    if ai_1 != arr[1]:
                        tmp = ai_1
                        ai_1 = ai_2
                        ai_2 = tmp
                    StatDict[ai_1]["win"] += 1.0
                    StatDict[ai_2]["lose"] += 1.0
                    ScoreDict[ai_1][ai_2] += 1.0
                else:
                    StatDict[ai_1]["win"] += 0.5
                    StatDict[ai_1]["lose"] += 0.5
                    StatDict[ai_2]["win"] += 0.5
                    StatDict[ai_2]["lose"] += 0.5
                    ScoreDict[ai_2][ai_1] += 0.5
                    ScoreDict[ai_1][ai_2] += 0.5

    print_result()
'''
