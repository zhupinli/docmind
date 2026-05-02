-- Single-dimension rate limit script.
-- Implements an atomic sliding-window token limiter.

-- Arguments:
-- KEYS[1]: rate limit key
-- ARGV[1]: current timestamp in milliseconds
-- ARGV[2]: requested permits
-- ARGV[3]: window size in milliseconds
-- ARGV[4]: max permits in the window
-- ARGV[5]: unique request id

local key = KEYS[1]
local now_ms = tonumber(ARGV[1])
local permits = tonumber(ARGV[2]) --本次请求需要消耗几个令牌。
local interval = tonumber(ARGV[3]) --限流窗口大小。
local max_tokens = tonumber(ARGV[4])
local request_id = ARGV[5]

local value_key = key .. ":value" -- 保存当前剩余令牌数；rate_limit:upload:ip:192.168.1.1:value = 7
local permits_key = key .. ":permits" -- 一个 ZSet，保存每次请求记录

local current_val = tonumber(redis.call("get", value_key)) or max_tokens

local expired_values = redis.call("zrangebyscore", permits_key, 0, now_ms - interval)
if #expired_values > 0 then
    local expired_count = 0
    for _, v in ipairs(expired_values) do
        local p = tonumber(string.match(v, ":(%d+)$"))
        if p then
            expired_count = expired_count + p
        end
    end

    redis.call("zremrangebyscore", permits_key, 0, now_ms - interval)

    if expired_count > 0 then
        current_val = math.min(max_tokens, current_val + expired_count)
    end
end

if current_val < permits then
    return 0
end

local permit_record = request_id .. ":" .. permits
redis.call("zadd", permits_key, now_ms, permit_record)
redis.call("set", value_key, current_val - permits)

local expire_time = math.ceil(interval * 2 / 1000)
if expire_time < 1 then expire_time = 1 end
redis.call("expire", value_key, expire_time)
redis.call("expire", permits_key, expire_time)

return 1
