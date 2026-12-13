FROM mcr.microsoft.com/dotnet/sdk:8.0 AS build
WORKDIR /src
COPY ["src/EInvoiceGateway.csproj", "src/"]
RUN dotnet restore "src/EInvoiceGateway.csproj"
COPY . .
WORKDIR "/src/src"
RUN dotnet publish "EInvoiceGateway.csproj" -c Release -o /app/publish /p:UseAppHost=false

FROM mcr.microsoft.com/dotnet/aspnet:8.0 AS final
WORKDIR /app
COPY --from=build /app/publish .
EXPOSE 5001
ENTRYPOINT ["dotnet", "EInvoiceGateway.dll"]